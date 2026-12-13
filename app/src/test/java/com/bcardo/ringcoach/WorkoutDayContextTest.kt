package com.bcardo.ringcoach

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

class WorkoutDayContextTest {
    private val date = LocalDate.of(2026, 1, 1)
    private val baselines = listOf(ExerciseBaseline("Day 1 Push", "Press", "", date, 1),
        ExerciseBaseline("Day 2 Pull", "Pulldown", "", date, 1))
    private fun turn(text: String, day: Int? = 2) = PendingWorkoutTurn("new", date, 2, text, null, WorkoutDayState(), "pending", day)
    private fun delta(exercise: String) = WorkoutDelta(listOf(WorkoutChange("add", emptyList(), exercise, "80x8x3", "1. 80x8x3", "completed")), emptyList())

    @Test fun sameDateDeclarationUnderstandsChineseAdjacentToDayAndIgnoresFutureAndDatabaseQuestions() {
        assertEquals(2, WorkoutDayContext.declared("今天day2，过一会儿发具体运动内容"))
        assertEquals(1, WorkoutDayContext.declared("下面是今天的day1"))
        assertNull(WorkoutDayContext.declared("明天Day3\n数据库里day1的记录错了"))
    }
    @Test fun wrongDayNumberedMappingCannotPassEvenWithVerbatimPerformance() {
        try { WorkoutDayContext.validate(turn("1. 80x8x3"), delta("Press"), baselines); fail() }
        catch (e: WorkoutValidationException) { assertEquals("numbered_exercise_mismatch", e.code) }
        WorkoutDayContext.validate(turn("1. 80x8x3"), delta("Pulldown"), baselines)
    }
    @Test fun currentExplicitDayOverridesEarlierDayAndMissingDayCannotGuess() {
        WorkoutDayContext.validate(turn("Day1\n1. 80x8x3"), delta("Press"), baselines)
        try { WorkoutDayContext.validate(turn("1. 80x8x3", null), delta("Press"), baselines); fail() }
        catch (e: WorkoutValidationException) { assertEquals("numbered_day_ambiguous", e.code) }
    }
    @Test fun shortenedQuoteCannotBypassNumberMappingAndMultipleDaysCannotInheritOldDay() {
        val shortened = delta("Press").copy(changes = delta("Press").changes.map { it.copy(evidence = "80x8x3") })
        try { WorkoutDayContext.validate(turn("1. 80x8x3"), shortened, baselines); fail() }
        catch (e: WorkoutValidationException) { assertEquals("numbered_exercise_mismatch", e.code) }
        assertNull(WorkoutDayContext.selected(turn("Day1\nDay2\n1. 80x8x3")))
    }
    @Test fun wrongMappingGetsOneRepairWithSameDayHintAndOriginalQuote() {
        var calls = 0
        val result = WorkoutDeltaExtractor.extract(turn("1. 80x8x3"), baselines, "Extract", "synthetic-key", post = { request, _ ->
            calls++
            val data = JSONObject(request.getJSONArray("messages").getJSONObject(1).getString("content"))
            assertEquals(2, data.getInt("declared_training_day"))
            val row = JSONObject().put("operation", "add").put("target_ids", JSONArray()).put("status", "completed")
                .put("exercise", if (calls == 1) "Press" else "Pulldown")
            if (calls == 1) row.put("evidence", "80x8x3").put("performance", "80x8x3")
            else row.put("quote_id", "q0").put("performance_source", "new_quote")
            val answer = JSONObject().put("changes", JSONArray().put(row)).put("unresolved", JSONArray())
            JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop").put("message", JSONObject().put("content", answer.toString())))).toString()
        })
        assertEquals(2, calls)
        assertEquals("Pulldown", result.records.single().observation.exercise)
        assertEquals("80x8x3", result.records.single().observation.performance)
    }
}
