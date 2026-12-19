package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CoachingDecisionBriefTest {
    @Test fun simpleRepeatedSetsAndOmittedLoadAreCountedWithoutConvertingLoad() {
        assertEquals("15" to listOf(9,9,7,7), CoachingDecisionBrief.repetitions("2. 15x9x2,'15x7x2, 感觉累",2))
        assertEquals("12.5" to listOf(10,9,5), CoachingDecisionBrief.repetitions("1.12.5x10, x9, x5, 无其他条件",1))
        assertEquals("27.5" to listOf(8,8), CoachingDecisionBrief.repetitions("27.5x8x2",27))
        assertNull(CoachingDecisionBrief.repetitions("15x9, 12.5x8",1))
        assertNull(CoachingDecisionBrief.repetitions("(12+8)x10x3",1))
        assertNull(CoachingDecisionBrief.repetitions("3 x 8 at 20 kg",1))
    }

    @Test fun currentCountsAreComparedOnlyToAnExplicitMatchingSavedLoadReference() {
        val source = JSONObject().put("request_date","2026-06-01")
            .put("exercise_baselines",JSONArray().put(JSONObject().put("exercise","Synthetic press")
                .put("exercise_number",1).put("reference_notes","单边12.5 lbs；上次9/8/7；保持原记法")))
            .put("latest_workout_records",JSONArray().put(JSONObject().put("date","2026-06-01")
                .put("exercise","Synthetic press").put("status","completed").put("performance","12.5x10, x9, x5")))
        val before = source.toString()
        val comparison = CoachingDecisionBrief.build(source).getJSONArray("workout_comparisons").getJSONObject(0)
        assertEquals(24,comparison.getInt("reported_total_repetitions"))
        assertEquals(24,comparison.getInt("reference_total_repetitions"))
        assertEquals(before,source.toString())
        source.getJSONArray("latest_workout_records").getJSONObject(0).put("performance","12.5 kg x 10, x9, x5")
        assertEquals(0,CoachingDecisionBrief.build(source).getJSONArray("workout_comparisons").length())
        source.getJSONArray("latest_workout_records").getJSONObject(0).put("date","2026-05-31")
        assertEquals(0,CoachingDecisionBrief.build(source).getJSONArray("workout_comparisons").length())
    }

    @Test fun strategyOrientationRemovesCausalRationaleWhileOriginalAndCurrentTotalsRemainIntact() {
        val plan = "TDEE：1900 kcal\n蛋白质：100–110g（上限130g，防止某机制；晚餐40g）\n碳水：160g；晚餐保留40g慢碳托底某机制"
        val source = JSONObject().put("request_date","2026-06-01").put("diet_plan",plan)
            .put("progress_submission",JSONObject().put("text","今天吃了午餐"))
            .put("daily_nutrition",JSONArray().put(JSONObject().put("date","2026-06-01").put("status","complete")
                .put("nutrition",JSONObject().put("coverage","partial_day").put("intake_kcal",NutritionValue(500.0,"estimated","source").toJson()))))
        val brief = CoachingDecisionBrief.build(source)
        val excerpt = brief.getJSONArray("saved_strategy_excerpt").toString()
        assertTrue(excerpt.contains("1900 kcal")); assertTrue(excerpt.contains("130g")); assertTrue(excerpt.contains("晚餐40g"))
        assertFalse(excerpt.contains("某机制"))
        assertEquals(plan,source.getString("diet_plan"))
        assertEquals(500.0,brief.getJSONObject("recorded_nutrition").getJSONObject("intake_kcal").getDouble("value"),0.0)
        source.put("coaching_brief",JSONObject().put("version","stale").put("focus_input","Old input"))
        val request = QwenClient.request(source,"Coach",false)
        val sent = JSONObject(request.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("今天吃了午餐",sent.getJSONObject("coaching_brief").getString("focus_input"))
    }
}
