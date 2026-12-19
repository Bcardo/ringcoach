package com.bcardo.ringcoach

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.Instant
import java.util.UUID

/** Explicit private staged clarification; validates food coverage before accepting revised facts. */
@RunWith(AndroidJUnit4::class)
class IncompleteIntakeOwnerRecoveryTest {
    @Test fun refreshSemanticAdvice() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("refresh_semantic_advice") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null && store.nextPendingNutrition() == null)
                val date = store.readableDatabase.rawQuery("SELECT date FROM progress_submissions ORDER BY rowid DESC LIMIT 1", null).use {
                    check(it.moveToFirst()); LocalDate.parse(it.getString(0))
                }
                val previous = requireNotNull(store.latestCoachCard(date))
                val data = JSONObject(previous.contextJson)
                check(data.optString("coaching_trigger") != "owner_requested_semantic_advice_repair")
                val policy = context.assets.open("coaching-policy.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val fresh = store.readyCoachingContext(date, policy).toJson()
                for (key in fresh.keys()) data.put(key, fresh.get(key))
                data.remove("previous_advice"); data.remove("request_manifest")
                data.put("request_at", Instant.now().toString()).put("coaching_trigger", "owner_requested_semantic_advice_repair")
                    .put("telemetry_status", "retained_capture")
                data.optJSONObject("telemetry")?.let { data.put("telemetry", ProgressHealth.retained(it)) }
                val prompt = context.assets.open("coach-system.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val packaged = CoachingRequestPackager.prepare(data, prompt, onSize = { CoachingRequestSizeStore.record(context, it) })
                val advice = QwenClient.response(QwenClient.post(packaged.request, requireNotNull(QwenCredentials(context).read())))
                // Stage a private owner-review artifact: keyword absence cannot prove semantic correctness.
                File(context.filesDir, "owner-semantic-advice-review.json").writeText(JSONObject()
                    .put("date", date.toString()).put("prompt_version", COACH_PROMPT_VERSION)
                    .put("context", packaged.retainedContext).put("advice", advice.toJson()).toString(), Charsets.UTF_8)
            }
        }
    }

    @Test fun applyReviewedSemanticAdvice() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("semantic_advice_reviewed") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "owner-semantic-advice-review.json")
        val reviewed = JSONObject(file.readText(Charsets.UTF_8))
        check(reviewed.getString("prompt_version") == COACH_PROMPT_VERSION)
        val date = LocalDate.parse(reviewed.getString("date"))
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null && store.nextPendingNutrition() == null)
                val saved = requireNotNull(IncrementalNutritionStore(store.readableDatabase).confirmed(date))
                val history = reviewed.getJSONObject("context").getJSONArray("daily_nutrition")
                val proposed = (0 until history.length()).map { history.getJSONObject(it) }
                    .single { it.getString("date") == date.toString() }.getJSONObject("nutrition")
                check(MEAL_FIELDS.all { saved.values.getValue(it).value == proposed.getJSONObject(it).getDouble("value") })
                check(saved.foodItems.size == proposed.getJSONArray("food_items").length())
                val advice = CoachAdvice.decode(reviewed.getJSONObject("advice").toString())
                val author = if (reviewed.optBoolean("agent_reviewed")) "owner-reviewed-assistant" else QWEN_MODEL
                store.saveCoachCard(SavedCoachCard(UUID.randomUUID().toString(), date, Instant.now(), author,
                    COACH_PROMPT_VERSION, reviewed.getJSONObject("context").toString(), advice))
                ProgressRuntime.changed()
            }
        }
        file.delete()
        Unit
    }

    @Test fun applyStagedSemanticClarification() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("repair_intake_semantics") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "owner-intake-semantic-repair.json")
        val spec = JSONObject(file.readText(Charsets.UTF_8))
        val date = LocalDate.parse(spec.getString("date"))
        val id = spec.getString("correction_id")
        val clarification = spec.getString("clarification")
        check(clarification.isNotBlank())
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                if (store.progressSubmission(id) == null) {
                    check(store.nextPendingCoaching() == null && store.nextPendingNutrition() == null)
                    store.appendProgress(id, date, clarification, emptyList(), true)
                }
                val job = requireNotNull(store.nextPendingNutrition())
                check(job.revision == id && job.date == date)
                val original = requireNotNull(store.progressSubmission(spec.getString("original_submission_id"))).getString("text")
                val instructions = context.assets.open("nutrition-extraction.txt").bufferedReader(Charsets.UTF_8).use { it.readText() } +
                    "\n本次为用户明确澄清后的语义修复：旧模型混合条目及其reported作用范围可能错误，必须按原始文字和新澄清重新拆分核算；不锁定旧总蛋白，不强制沿用旧食品ID集合。保留无关食品和早餐例外。此前照片原件已释放，以下仅是原先识别留下的暂定照片观察，不能宣称重新看过照片。照片餐食可据此暂估，并在该条assumptions标明依据旧识别、配方/油量为假设；不得用它替换文字明确列出的其他食品。暂定照片观察：" + spec.getString("retained_photo_observation")
                val candidate = try {
                    NutritionExtractor.extract(job, instructions, emptyList(), requireNotNull(QwenCredentials(context).read()))
                } catch (failure: Exception) {
                    val code = (failure as? NutritionValidationException)?.code ?: "validation_or_request_failed"
                    val location = failure.stackTrace.take(4).joinToString(",") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
                    error("Semantic intake correction failed: $code; ${failure.javaClass.simpleName}; $location; private content withheld")
                }
                check(MEAL_FIELDS.all { candidate.values.getValue(it).value != null }) { "Estimate still incomplete" }
                NutritionInputCoverage.validate(job.copy(turn = job.turn!!.copy(input = original + "\n" + clarification)), candidate)
                val expected = spec.getJSONArray("expected_foods")
                val covered = mutableSetOf<String>()
                for (i in 0 until expected.length()) {
                    val wanted = expected.getJSONObject(i)
                    val aliases = wanted.getJSONArray("aliases").let { a -> (0 until a.length()).map { a.getString(it) } }
                    val matches = candidate.foodItems.filter { food -> aliases.any { it in food.estimate.description } &&
                        NutritionInputCoverage.hasQuantity(food.portion, wanted.getDouble("amount"), wanted.getString("unit"))
                    }
                    check(matches.size == 1 && covered.add(matches.single().id)) { "Food coverage or separation failed" }
                    if (wanted.has("protein_less_than")) check(requireNotNull(matches.single().estimate.values["protein_grams"]) < wanted.getDouble("protein_less_than"))
                }
                check(candidate.foodItems.size >= spec.getInt("minimum_food_items")) { "Photo meal or explicit foods omitted" }
                check(candidate.foodItems.any { it.id !in covered && it.estimate.assumptions.isNotEmpty() }) { "Retained photo estimate lacks its own assumptions" }
                check(candidate.values.getValue("protein_grams").kind == "estimated") { "Local nutrient amount is still treated as reported daily total" }
                check(candidate.breakfast == job.turn.previous?.breakfast) { "Breakfast override changed" }
                check(store.applyNutritionExtraction(job, candidate))
                ProgressRuntime.changed()
            }
            // Only the newly appended clarification remains to be processed; completed workouts are not replayed.
            ProgressProcessor(context).run()
            JournalStore(context).use { store ->
                val card = requireNotNull(store.latestCoachCard(date))
                check(card.id == id && store.nextPendingCoaching() == null) { "Corrected intake still awaits advice" }
                val saved = requireNotNull(IncrementalNutritionStore(store.readableDatabase).confirmed(date))
                check(MEAL_FIELDS.all { saved.values.getValue(it).value != null })
            }
        }
        file.delete()
        Unit
    }
}
