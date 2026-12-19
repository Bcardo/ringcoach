package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CoachingParagraphsTest {
    private val complete = CoachAdvice(listOf("先看当前记录，再选择一个适合下次尝试的小调整。"),listOf("按保存目标评价，优先调整最影响当前决定的一项。"),listOf("观察下次表现。"))
    private val fragment = complete.copy(training=listOf("训练记录已经核对，完成量维持但后组吃力，接下来我会先按","供能不足"))
    private fun wire(advice: CoachAdvice) = JSONObject().put("choices",JSONArray().put(JSONObject().put("finish_reason","stop")
        .put("message",JSONObject().put("content",advice.toJson().toString())))).toString()

    @Test fun validShortReplyAndCompleteParagraphsStayUsable() {
        assertFalse(CoachingParagraphs.fragmented(complete))
        assertFalse(CoachingParagraphs.fragmented(complete.copy(training=listOf("按原计划练。"))))
        assertTrue(CoachingParagraphs.fragmented(fragment))
        assertTrue(CoachingParagraphs.fragmented(fragment.copy(training=listOf("diet ["))))
    }

    @Test fun fragmentedCoachingGetsOneCorrectiveResponseWithoutMutatingOriginalRequest() {
        val request = QwenClient.request(JSONObject().put("request_date","2026-06-01"),"Coach")
        val before = request.toString()
        var calls = 0
        val response = QwenClient.postWithCoachingRepair(request,"synthetic-key") { sent,_ ->
            calls++
            if (calls == 2) assertTrue(sent.toString().contains("coach_fragmented_paragraph"))
            wire(if (calls == 1) fragment else complete)
        }
        assertEquals(complete,QwenClient.response(response))
        assertEquals(2,calls); assertEquals(before,request.toString())
    }

    @Test fun secondFragmentRemainsExplicitAndCannotLoop() {
        var calls = 0
        val raw = QwenClient.postWithCoachingRepair(QwenClient.request(JSONObject(),"Coach"),"synthetic-key") { _,_ -> calls++; wire(fragment) }
        assertEquals(2,calls)
        try { QwenClient.response(raw); fail("Fragment saved") } catch (e: IllegalArgumentException) { assertEquals("coach_fragmented_paragraph",e.message) }
    }

    @Test fun nonCoachingRequestsNeverEnterCoachingRepair() {
        val request = JSONObject().put("response_format",JSONObject().put("json_schema",JSONObject().put("name","daily_nutrition")))
        var calls = 0
        QwenClient.postWithCoachingRepair(request,"synthetic-key") { _,_ -> calls++; wire(fragment) }
        assertEquals(1,calls)
    }
}
