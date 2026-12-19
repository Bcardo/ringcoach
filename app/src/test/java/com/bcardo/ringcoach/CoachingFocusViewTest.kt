package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CoachingFocusViewTest {
    @Test fun actualCoachingContextExportEnablesTheSelectedStyleAtRequestLevel() {
        val context = CoachingContext(LocalDate.of(2026,6,1),CoachingSettings(instructions="Saved preference"),emptyList(),emptyList(),emptyList())
            .toJson().put("progress_submission",JSONObject().put("text","今天午饭后训练"))
        val request = CoachingRequestPackager.prepare(context,"Coach").request
        val sent = JSONObject(request.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(CoachingFocusView.SCOPE,sent.getString("wire_context_scope"))
    }
    private fun source(input: String) = JSONObject().put("request_date","2026-06-01")
        .put("coaching_style",CoachingFocusView.STYLE).put("instructions","Saved preference")
        .put("diet_plan","TDEE 1900 kcal\n蛋白质100–110g；防止旧假设")
        .put("progress_submission",JSONObject().put("text",input))
        .put("telemetry",JSONObject().put("current_night",JSONObject().put("heart_rate_series",JSONArray())))
        .put("nightly_recovery",JSONObject().put("records",JSONArray()))
        .put("daily_nutrition",JSONArray().put(JSONObject().put("date","2026-06-01").put("status","complete")
            .put("nutrition",JSONObject().put("coverage","partial_day")
                .put("intake_kcal",NutritionValue(500.0,"estimated","Original evidence").toJson()))))

    @Test fun trainingDietViewRetainsFullSourcesInArchiveAndDeclaresWhatWasNotSent() {
        val original = source("今天午饭，训练吃力")
        val before = original.toString()
        val result = CoachingRequestPackager.prepare(original,"Coach")
        val sent = JSONObject(result.request.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(CoachingFocusView.SCOPE,sent.getString("wire_context_scope"))
        assertFalse(sent.has("telemetry"))
        assertTrue(result.retainedContext.has("telemetry"))
        assertEquals(original.getString("diet_plan"),result.retainedContext.getString("diet_plan"))
        assertFalse(sent.getString("diet_plan").contains("旧假设"))
        assertEquals(500.0,sent.getJSONArray("daily_nutrition").getJSONObject(0).getJSONObject("nutrition").getJSONObject("intake_kcal").getDouble("value"),0.0)
        assertEquals("Original evidence",result.retainedContext.getJSONArray("daily_nutrition").getJSONObject(0).getJSONObject("nutrition").getJSONObject("intake_kcal").getString("evidence"))
        assertTrue(result.retainedContext.getJSONObject("request_manifest").getJSONArray("omissions").toString().contains("question_focused"))
        assertEquals(before,original.toString())
        assertEquals(result.size.requestBytes,result.request.toString().toByteArray(Charsets.UTF_8).size)
        assertFalse(result.retainedContext.getBoolean("wire_context_is_view"))
        val again = CoachingRequestPackager.prepare(result.retainedContext,"Coach")
        val resent = JSONObject(again.request.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertFalse(resent.has("telemetry"))
        assertTrue(again.retainedContext.has("telemetry"))
        val healthQuestion = JSONObject(result.retainedContext.toString())
        healthQuestion.getJSONObject("progress_submission").put("text","昨晚睡眠和恢复如何")
        val healthRequest = CoachingRequestPackager.prepare(healthQuestion,"Coach").request
        val healthSent = JSONObject(healthRequest.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertTrue(healthSent.has("telemetry"))
        assertFalse(healthSent.has("wire_context_scope"))
    }

    @Test fun explicitRecoveryQuestionAndMorningKeepHealthEvidencePath() {
        val recovery = source("昨晚睡眠和恢复怎么样")
        assertFalse(CoachingFocusView.eligible(recovery))
        assertTrue(CoachingFocusView.build(recovery).has("telemetry"))
        assertFalse(CoachingFocusView.eligible(source("")))
    }
}
