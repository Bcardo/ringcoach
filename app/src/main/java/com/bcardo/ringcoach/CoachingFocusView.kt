package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject

/** A question-specific model view. Full canonical evidence remains in the retained snapshot. */
internal object CoachingFocusView {
    const val STYLE = "explained-v1"
    const val SCOPE = "explained-training-diet-v1"
    private val kept = setOf("request_date", "request_at", "request_timezone", "history_start", "coaching_trigger",
        "coaching_style", "progress_submission", "progress_submission_id", "nutrition_turn_ids", "owner_clarification",
        "routine", "diet_plan", "instructions", "exercise_baselines", "latest_workout_records", "training_extraction_status",
        "daily_nutrition", "standing_breakfast_rule", "supplement_history", "nightly_recovery", "coaching_brief")

    fun eligible(source: JSONObject): Boolean {
        if (source.optString("coaching_style") != STYLE) return false
        val input = source.optJSONObject("progress_submission")?.optString("text").orEmpty()
        return input.isNotBlank() && !Regex("(?i)睡眠|HRV|心率|恢复|戒指|昨晚|昨夜|体温|血氧|sleep|recovery|heart.rate").containsMatchIn(input)
    }

    fun build(source: JSONObject): JSONObject {
        if (source.optBoolean("wire_context_is_view")) return JSONObject(source.toString())
        if (!eligible(source)) return JSONObject(source.toString()).apply {
            remove("wire_context_scope"); remove("wire_context_is_view"); remove("context_scope")
        }
        val brief = CoachingDecisionBrief.build(source)
        return JSONObject().apply {
            for (key in kept) if (source.has(key)) put(key, source.get(key))
            // Deep copy before reducing repeated source text; owner data is never modified.
        }.let { selected -> JSONObject(selected.toString()).apply {
            put("coaching_brief", brief).put("wire_context_scope", SCOPE).put("wire_context_is_view", true)
            put("context_scope", "Current training/diet question: original input, confirmed nutrition, saved goals, workout references and current vendor recovery summary. Raw sensor traces and unrelated history are not sent in this view.")
            put("diet_plan", "已保存目标/偏好摘要；历史生理解释仅作假设，不作本次事实。\n" +
                brief.getJSONArray("saved_strategy_excerpt").let { lines -> (0 until lines.length()).joinToString("\n") { lines.getString(it) } })
            optJSONObject("supplement_history")?.let { history ->
                history.remove("standing_plan")
                history.put("standing_plan_ref", "user_saved_settings").put("standing_plan_source", "current_saved_strategy_excerpt")
            }
            optJSONArray("daily_nutrition")?.let { days ->
                for (i in 0 until days.length()) days.optJSONObject(i)?.optJSONObject("nutrition")?.let { nutrition ->
                    for (field in NUTRITION_FIELDS) nutrition.optJSONObject(field)?.remove("evidence")
                }
            }
            optJSONArray("latest_workout_records")?.let { records ->
                for (i in 0 until records.length()) records.optJSONObject(i)?.let {
                    it.remove("evidence"); it.remove("update_evidence")
                }
            }
        } }
    }

    fun omittedSections(source: JSONObject, view: JSONObject): List<String> =
        if (view.optString("wire_context_scope") != SCOPE) emptyList()
        else source.keys().asSequence().filter { it !in kept && it !in setOf("request_manifest", "wire_context_scope", "wire_context_is_view", "context_scope") }.toList()
}
