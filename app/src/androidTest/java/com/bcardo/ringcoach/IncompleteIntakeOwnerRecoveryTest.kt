package com.bcardo.ringcoach

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Explicit repair of the latest accepted incomplete estimate; never prints personal data. */
@RunWith(AndroidJUnit4::class)
class IncompleteIntakeOwnerRecoveryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun asset(name: String) = context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test fun repairLatestIncompleteIntake() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("repair_incomplete_intake") == "true")
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null && store.nextPendingNutrition() == null)
                val db = store.writableDatabase
                val latest = db.rawQuery("""SELECT p.rowid,p.id,p.date,p.text,p.photo_ids,t.source_diet,t.source_additional,
                    t.result_json FROM progress_submissions p JOIN nutrition_turns t ON t.submission_id=p.id
                    WHERE t.status='complete' ORDER BY p.rowid DESC LIMIT 1""", null).use { row ->
                    check(row.moveToFirst()); (0..7).map { row.getString(it) }
                }
                val id = latest[1]
                val date = LocalDate.parse(latest[2])
                val currentRaw = db.rawQuery("SELECT submission_id,result_json FROM daily_food_state WHERE date=?",
                    arrayOf(date.toString())).use { row ->
                    check(row.moveToFirst() && row.getString(0) == id); row.getString(1)
                }
                val current = NutritionExtractor.decode(currentRaw, nutritionSource(latest[5], latest[6]))
                check(current.values.getValue("intake_kcal").value == null && current.foodItems.isNotEmpty())
                val photoStore = PhotoMealStore(db)
                val photoIds = JSONArray(latest[4]).let { ids -> (0 until ids.length()).map { ids.getString(it) } }
                val available = photoIds.mapNotNull { photo -> photoStore.image(photo)?.takeIf { it.isNotEmpty() }?.let { photo to it } }
                val turn = NutritionTurn(id, latest[3], available.map { it.first }, latest[0].toLong(), id, current, "complete")
                val job = PendingNutrition(date, id, latest[5], latest[6] + "\n" + DailyFoodState.evidenceContext(current), true,
                    turn, store.readSettings("").diet)
                val recoveryInstruction = "\n本次是用户要求修复先前不完整估算，允许修正previous_daily_state中营养不完整的食品并准确列入revised_food_ids；保留食品ID、原有来源和所有未涉及的已确认食品。根据原始输入和已转换的食材及份量主动暂估，不需用户再拆分克重。已释放的照片未再次提供，不能宣称重新看过照片；使用已有食材描述并注明合理假设。明确直接报告的营养值保留含义。"
                val candidate = try {
                    NutritionExtractor.extract(job, asset("nutrition-extraction.txt") + recoveryInstruction, available,
                        requireNotNull(QwenCredentials(context).read()))
                } catch (_: Exception) { error("Incomplete intake recovery extraction failed; personal diagnostics withheld") }
                check(MEAL_FIELDS.all { candidate.values.getValue(it).value != null }) { "Recovery still lacks a usable estimate" }
                for (field in MEAL_FIELDS) {
                    val previous = current.values.getValue(field)
                    if (previous.kind == "reported") check(candidate.values.getValue(field).value == previous.value)
                }
                check(candidate.foodItems.map { it.id }.toSet() == current.foodItems.map { it.id }.toSet())
                check(candidate.foodItems.all { food -> food.submissionIds == current.foodItems.single { it.id == food.id }.submissionIds })
                db.beginTransaction()
                try {
                    check(db.rawQuery("SELECT result_json FROM daily_food_state WHERE date=?", arrayOf(date.toString())).use {
                        it.moveToFirst(); it.getString(0) == currentRaw
                    })
                    db.execSQL("UPDATE nutrition_turns SET status='pending' WHERE submission_id=? AND status='complete'", arrayOf(id))
                    check(store.applyNutritionExtraction(job, candidate))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                ProgressRuntime.changed()
            }
        }
    }

    @Test fun refreshRecoveredIntakeAdvice() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("refresh_incomplete_intake") == "true")
        ProgressRuntime.mutex.withLock {
            JournalStore(context).use { store ->
                check(store.nextPendingCoaching() == null)
                val date = store.readableDatabase.rawQuery("SELECT date FROM progress_submissions ORDER BY rowid DESC LIMIT 1", null).use {
                    check(it.moveToFirst()); LocalDate.parse(it.getString(0))
                }
                val state = requireNotNull(IncrementalNutritionStore(store.readableDatabase).confirmed(date))
                check(MEAL_FIELDS.all { state.values.getValue(it).value != null })
                val previous = requireNotNull(store.latestCoachCard(date))
                val data = JSONObject(previous.contextJson)
                check(data.optString("coaching_trigger") != "owner_requested_incomplete_intake_repair")
                val fresh = store.readyCoachingContext(date, asset("coaching-policy.md")).toJson()
                for (key in fresh.keys()) data.put(key, fresh.get(key))
                data.remove("previous_advice"); data.remove("request_manifest")
                data.put("request_at", Instant.now().toString()).put("coaching_trigger", "owner_requested_incomplete_intake_repair")
                    .put("telemetry_status", "retained_capture")
                data.optJSONObject("telemetry")?.let { data.put("telemetry", ProgressHealth.retained(it)) }
                val packaged = CoachingRequestPackager.prepare(data, asset("coach-system.txt"), onSize = { CoachingRequestSizeStore.record(context, it) })
                val advice = try {
                    QwenClient.response(QwenClient.post(packaged.request, requireNotNull(QwenCredentials(context).read())))
                } catch (_: Exception) { error("Recovered intake advice request failed; personal diagnostics withheld") }
                store.saveCoachCard(SavedCoachCard(UUID.randomUUID().toString(), date, Instant.now(), QWEN_MODEL,
                    COACH_PROMPT_VERSION, packaged.retainedContext.toString(), advice))
                ProgressRuntime.changed()
            }
        }
    }
}
