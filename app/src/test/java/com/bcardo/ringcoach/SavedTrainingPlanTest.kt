package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SavedTrainingPlanTest {
    private fun row(day: String, name: String) = JSONObject().put("training_day", day)
        .put("exercise", name).put("reference_notes", "2 × 8; per hand; starting estimate")
    private fun routine(rows: JSONArray): String {
        var day = ""
        var number = 0
        return SavedTrainingPlan.PREFIX + "生效日期：2026-12-05\nPush / pull / rest; flexible\n" + buildString {
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                if (day != row.getString("training_day")) {
                    day = row.getString("training_day"); number = 0
                    append("## $day\n")
                }
                number++
                append("$number. ${row.getString("exercise")} | ${row.getString("reference_notes")}\n")
            }
        }
    }

    @Test fun keepsOrderNumbersAlternativesAndPrescriptionProvenance() {
        val plan = SavedTrainingPlan.parse(routine(JSONArray().put(row("Day 1", "Press"))
            .put(row("Day 1", "Dumbbell / cable raise")).put(row("Day 2", "Row"))))!!
        assertEquals(listOf(1, 2, 1), plan.exercises.map { it.exerciseNumber })
        assertEquals("Dumbbell / cable raise", plan.exercises[1].exercise)
        assertEquals("planned_prescription", plan.exercises.first().toJson().getString("record_kind"))
        assertTrue(plan.exercises.first().referenceNotes.contains("starting estimate"))
    }
    @Test fun leavesLegacyFreeTextAlone() { assertNull(SavedTrainingPlan.parse("existing personal routine")) }
    @Test fun acceptsWindowsLineEndings() {
        val text = routine(JSONArray().put(row("Day 1", "Press")))
        assertEquals(SavedTrainingPlan.parse(text), SavedTrainingPlan.parse(text.replace("\n", "\r\n")))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsNonsequentialExerciseNumbers() {
        SavedTrainingPlan.parse(routine(JSONArray().put(row("Day 1", "Press"))).replace("1. Press", "2. Press"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsDuplicateNumberingAmbiguity() {
        SavedTrainingPlan.parse(routine(JSONArray().put(row("Day 1", "Press")).put(row("Day 1", "Press"))))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsEmptyPlan() {
        SavedTrainingPlan.parse(routine(JSONArray()))
    }
}
