package com.bcardo.ringcoach

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Opt-in, owner-authorized repair. No source text, readings, responses or identifiers in test output. */
@RunWith(AndroidJUnit4::class)
class DatedInputOwnerRecoveryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun asset(name: String) = context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test fun repairHistoricalNumberedDay() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("repair_numbered_day") == "true")
        val date = LocalDate.parse(requireNotNull(args.getString("recovery_date")))
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null)
                val db = store.writableDatabase
                val saved = db.rawQuery("SELECT submission_id,result_json,through_rowid FROM daily_workout_state WHERE date=?", arrayOf(date.toString())).use {
                    check(it.moveToFirst()); Triple(it.getString(0), it.getString(1), it.getLong(2))
                }
                val original = WorkoutDayState.decode(JSONObject(saved.second))
                val submission = requireNotNull(store.progressSubmission(saved.first))
                val input = submission.getString("text")
                val declared = db.rawQuery("SELECT text FROM progress_submissions WHERE date=? AND rowid<? ORDER BY rowid DESC",
                    arrayOf(date.toString(), saved.third.toString())).use {
                    var day: Int? = null
                    while (day == null && it.moveToNext()) day = WorkoutDayContext.declared(it.getString(0))
                    requireNotNull(day)
                }
                val baselines = store.readCoachingContext(date, "").exercises
                val expected = baselines.filter { WorkoutDayContext.dayNumber(it.trainingDay) == declared }
                val numbered = Regex("^\\s*(\\d+)(?:\\.\\s+|、\\s*)")
                val lines = input.lines().filter { numbered.containsMatchIn(it) }
                check(lines.size == expected.size && lines.isNotEmpty())
                check(original.records.isNotEmpty() && original.unresolved.isNotEmpty())
                check(original.records.all { it.sources == listOf(saved.first) && input.contains(it.observation.evidence) })
                check(original.records.any { fact ->
                    val n = numbered.find(fact.observation.evidence)?.groupValues?.get(1)?.toInt()
                    expected.singleOrNull { it.exerciseNumber == n }?.exercise != fact.observation.exercise
                }) { "No eligible training-day mismatch remains" }
                val turn = PendingWorkoutTurn(saved.first, date, saved.third, input, saved.first, WorkoutDayState(), "pending", declared)
                // Correct identities deterministically. Capacities and existing completion statuses stay verbatim.
                val corrected = original.records.map { fact ->
                    val n = numbered.find(fact.observation.evidence)!!.groupValues[1].toInt()
                    fact.copy(observation = fact.observation.copy(exercise = expected.single { it.exerciseNumber == n }.exercise))
                }
                val missing = lines.filter { line -> corrected.none { it.observation.evidence == line } }
                check(missing.size == original.unresolved.size && missing.all { line -> original.unresolved.any { it.evidence == line } })
                // Re-recognize only the previously unresolved line, with an explicit Day declaration.
                val unresolvedInput = "Day $declared\n" + missing.joinToString("\n")
                val unresolvedTurn = turn.copy(input = unresolvedInput)
                val recognized = WorkoutDeltaExtractor.extract(unresolvedTurn, baselines, asset("workout-delta.txt"), requireNotNull(QwenCredentials(context).read()))
                check(recognized.unresolved.isEmpty() && recognized.records.size == missing.size)
                val added = recognized.records.map { fact ->
                    val sourceLine = missing.single { line -> line.contains(fact.observation.evidence) && line.contains(fact.observation.performance) }
                    val n = numbered.find(sourceLine)!!.groupValues[1].toInt()
                    check(expected.single { it.exerciseNumber == n }.exercise == fact.observation.exercise)
                    // Keep the whole original report and notes even if recognition quoted a shorter supported substring.
                    fact.copy(id = fact.id + ":day-context-recovery", observation = fact.observation.copy(
                        evidence = sourceLine, performance = sourceLine.replaceFirst(numbered, "")))
                }
                check(missing.all { line -> added.count { it.observation.evidence == line } == 1 })
                val candidate = WorkoutDayState(corrected + added)
                db.beginTransaction()
                try {
                    check(db.rawQuery("SELECT result_json FROM daily_workout_state WHERE date=?", arrayOf(date.toString())).use { it.moveToFirst(); it.getString(0) } == saved.second)
                    check(requireNotNull(store.progressSubmission(saved.first)).toString() == submission.toString())
                    db.execSQL("UPDATE workout_turns SET status='pending' WHERE submission_id=? AND status='complete'", arrayOf(saved.first))
                    check(IncrementalWorkoutStore(db).apply(turn, candidate))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                ProgressRuntime.changed()
            }
        }
    }

    @Test fun applyOwnerLunchClarification() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("repair_lunch") == "true")
        val date = LocalDate.parse(requireNotNull(args.getString("recovery_date")))
        val file = java.io.File(context.filesDir, "owner-recovery-clarification.txt")
        val clarification = file.readText(Charsets.UTF_8).trim()
        check(clarification.isNotBlank() && clarification.length < 1000)
        val correctionId = "owner-lunch-clarification-$date"
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null)
                val foods = IncrementalNutritionStore(store.readableDatabase).confirmed(date)!!
                check(foods.foodItems.size == 1 && MEAL_FIELDS.all { foods.values[it]?.value == null })
                check(store.progressSubmission(correctionId) == null) { "Clarification already submitted" }
                store.appendProgress(correctionId, date, clarification, emptyList(), true)
            }
        }
        file.delete()
        // The ordinary resumable pipeline recognizes only this clarification; it does not replay the workout.
        ProgressRuntime.mutex.withLock {
            ProgressProcessor(context).run()
            JournalStore(context).use { store ->
                val result = IncrementalNutritionStore(store.readableDatabase).confirmed(date)!!
                check(MEAL_FIELDS.all { result.values[it]?.value != null }) { "Lunch correction has not completed" }
                check(result.breakfast?.mode == "skipped")
                check(store.progressSubmission(correctionId) != null)
                check(store.latestCoachCard(date)?.id == correctionId) { "Correction still awaits coaching" }
            }
        }
    }

    @Test fun refreshHistoricalAdvice() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("refresh_numbered_advice") == "true")
        val date = LocalDate.parse(requireNotNull(args.getString("recovery_date")))
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                val previous = requireNotNull(store.latestCoachCard(date))
                val data = JSONObject(previous.contextJson)
                check(data.optString("coaching_trigger") != "owner_requested_numbered_day_repair")
                val fresh = store.readyCoachingContext(date, asset("coaching-policy.md")).toJson()
                for (key in fresh.keys()) data.put(key, fresh.get(key))
                data.remove("previous_advice"); data.remove("request_manifest")
                data.put("request_at", Instant.now().toString()).put("coaching_trigger", "owner_requested_numbered_day_repair")
                    .put("telemetry_status", "retained_capture")
                data.optJSONObject("telemetry")?.let { data.put("telemetry", ProgressHealth.retained(it)) }
                val packaged = CoachingRequestPackager.prepare(data, asset("coach-system.txt"), onSize = { CoachingRequestSizeStore.record(context, it) })
                val advice = QwenClient.response(QwenClient.post(packaged.request, requireNotNull(QwenCredentials(context).read())))
                store.saveCoachCard(SavedCoachCard(UUID.randomUUID().toString(), date, Instant.now(), QWEN_MODEL,
                    COACH_PROMPT_VERSION, packaged.retainedContext.toString(), advice))
                ProgressRuntime.changed()
            }
        }
    }
}
