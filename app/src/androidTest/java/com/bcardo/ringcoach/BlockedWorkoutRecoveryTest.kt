package com.bcardo.ringcoach

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Opt-in probe or guarded recovery of one saved turn. Responses never enter diagnostic logs. */
@RunWith(AndroidJUnit4::class)
class BlockedWorkoutRecoveryTest {
    @Test fun inspectSavedTurn() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val recover = args.getString("recover_saved_workout") == "true"
        assumeTrue(args.getString("inspect_blocked_workout") == "true" || recover)
        val date = LocalDate.parse(requireNotNull(args.getString("recovery_date")))
        val context = instrumentation.targetContext
        val report = JSONObject()
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                val turn = requireNotNull(IncrementalWorkoutStore(store.writableDatabase).next())
                check(turn.date == date && turn.status == "failed")
                val baselines = store.readCoachingContext(date, "").exercises
                val prompt = context.assets.open("workout-delta.txt").bufferedReader().use { it.readText() }
                var calls = 0
                try {
                    val result = WorkoutDeltaExtractor.extract(turn, baselines, prompt, requireNotNull(QwenCredentials(context).read()), post = { request, key ->
                        calls++
                        QwenClient.post(request, key).also { raw ->
                            try {
                                val answer = QwenClient.responseText(raw)
                                val delta = if (calls == 1) WorkoutDeltaExtractor.decode(answer) else WorkoutDeltaExtractor.decodeRepair(answer, turn)
                                val diagnostics = org.json.JSONArray()
                                delta.changes.forEach { change ->
                                    val evidenceValid = turn.input.contains(change.evidence)
                                    val performanceValid = change.evidence.contains(change.performance)
                                    fun squash(value: String) = value.filterNot { it.isWhitespace() }
                                    diagnostics.put(JSONObject().put("evidence_exact", evidenceValid)
                                        .put("evidence_whitespace_only", !evidenceValid && squash(turn.input).contains(squash(change.evidence)))
                                        .put("performance_in_quote", performanceValid)
                                        .put("performance_in_new_input", turn.input.contains(change.performance))
                                        .put("performance_whitespace_only", !performanceValid && squash(change.evidence).contains(squash(change.performance))))
                                }
                                report.put("attempt_$calls", diagnostics)
                            } catch (_: Exception) { report.put("decode_failed_$calls", true) }
                        }
                    }, onValidation = { code, attempt, _ -> report.put("validation_$attempt", code) })
                    report.put("validated", true).put("new_record_count", result.records.size - turn.previous.records.size)
                    if (recover) {
                        check(store.nextPendingNutrition() == null) { "Nutrition must already be complete" }
                        check(result.unresolved == turn.previous.unresolved) { "Recovery remains ambiguous; no facts changed" }
                        val numbered = turn.input.lines().filter { Regex("^\\s*\\d+[.、]").containsMatchIn(it) }
                        check(numbered.isNotEmpty() && numbered.all { line -> result.records.any {
                            line.contains(it.observation.evidence) || it.observation.evidence.contains(line)
                        } }) { "Recovery omitted report evidence; no facts changed" }
                        check(IncrementalWorkoutStore(store.writableDatabase).apply(turn, result))
                        ProgressWorkStore(store.writableDatabase).clearRetry("workout:${turn.id}")
                        ProgressRuntime.changed()
                        report.put("owner_data_changed", true).put("workout_recovered", true)
                        check(!ProgressProcessor(context).run()) { "Coaching requires a network retry" }
                        check(store.coachCard(turn.id) != null) { "Matching coaching response not saved" }
                        report.put("matching_coaching_saved", true)
                    }
                } catch (e: WorkoutValidationException) {
                    report.put("validated", false).put("code", e.code)
                }
                report.put("model_calls", calls)
                if (!report.has("owner_data_changed")) report.put("owner_data_changed", false)
            }
        }
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "WORKOUT_PROBE $report\n") })
        if (recover) check(report.optBoolean("matching_coaching_saved")) { "Saved-turn recovery did not complete" }
    }
}
