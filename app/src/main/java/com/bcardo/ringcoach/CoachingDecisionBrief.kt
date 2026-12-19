package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject

/** Derived orientation for the coach. Original evidence/settings remain intact beside it. */
internal object CoachingDecisionBrief {
    const val VERSION = "decision-brief-v1"
    private fun rows(value: JSONArray?) = (0 until (value?.length() ?: 0)).mapNotNull { value?.optJSONObject(it) }
    private val nutritionFields = listOf("protein_grams", "carbohydrate_grams", "fat_grams", "intake_kcal")

    fun build(source: JSONObject): JSONObject {
        val date = source.optString("request_date")
        val input = source.optJSONObject("progress_submission")?.optString("text").orEmpty()
        val brief = JSONObject().put("version", VERSION).put("request_date", date)
            .put("focus_input", input).put("source_scope", "Derived summary; original source facts and settings are retained separately.")
            .put("training_topic", Regex("(?i)day\\s*\\d|训练|卧推|推胸|臂屈伸|划船|下拉|游泳|\\d+\\s*[x×]\\s*\\d").containsMatchIn(input))
            .put("diet_topic", Regex("(?i)饮食|吃|餐|饭|碳水|蛋白|摄入|饿|营养|meal|diet").containsMatchIn(input))
            .put("next_training_day", "Not selected by a template alone; use next same-type session unless the input explicitly chooses a future day.")
        source.opt("owner_clarification")?.let { brief.put("owner_clarification", it) }
        val today = rows(source.optJSONArray("daily_nutrition")).firstOrNull { it.optString("date") == date }
        today?.optJSONObject("nutrition")?.let { nutrition ->
            val summary = JSONObject().put("status", today.optString("status")).put("coverage", nutrition.optString("coverage"))
            for (field in nutritionFields) nutrition.optJSONObject(field)?.let { row -> summary.put(field,
                JSONObject().put("value", row.opt("value") ?: JSONObject.NULL).put("kind", row.optString("kind"))) }
            val foods = rows(nutrition.optJSONArray("food_items")).map { food -> JSONObject().apply {
                for (field in listOf("description", "portion", "assumptions", "questions") + nutritionFields)
                    if (food.has(field)) put(field, food.get(field))
            } }
            summary.put("foods", JSONArray(foods))
            today.optJSONObject("standing_breakfast")?.let { summary.put("breakfast_mode", it.optString("mode")) }
            brief.put("recorded_nutrition", summary)
        }
        // Strip causal rationale from this orientation only, never from the owner's stored plan.
        val strategy = source.optString("diet_plan").lineSequence().filter {
            Regex("(?i)TDEE|kcal|蛋白质|碳水|脂肪|热量|protein|carbohydrate|calori").containsMatchIn(it)
        }.map { line -> line.replace("**", "").split(Regex("[，；;（）()]"))
            .map { it.replace(Regex("(?:以防|防止|托底|导致|引发|从而).*$"), "").trim() }
            .filter { it.isNotBlank() && !Regex("^从\\s*\\d.*(?:上调|下调|调整)").containsMatchIn(it) }.joinToString("；") }.toList()
        brief.put("saved_strategy_excerpt", JSONArray(strategy))
            .put("strategy_scope", "Owner targets/preferences and personal expenditure estimates; historical physiological explanations are hypotheses, not measurements.")
        val references = rows(source.optJSONArray("exercise_baselines"))
        val comparisons = rows(source.optJSONArray("latest_workout_records")).filter {
            it.optString("date") == date && it.optString("status") in setOf("completed", "partial")
        }.mapNotNull { current ->
            val matching = references.filter { it.optString("exercise") == current.optString("exercise") }
            if (matching.size != 1) return@mapNotNull null
            val reference = matching.single()
            val parsed = repetitions(current.optString("performance"), reference.optInt("exercise_number")) ?: return@mapNotNull null
            val notes = reference.optString("reference_notes")
            val load = Regex.escape(parsed.first)
            if (!Regex("(?<![0-9.])$load\\s*(?:lbs|kg|磅|公斤|千克)", RegexOption.IGNORE_CASE).containsMatchIn(notes)) return@mapNotNull null
            fun unit(value: String) = when (value.lowercase()) { "磅" -> "lbs"; "公斤", "千克" -> "kg"; else -> value.lowercase() }
            val explicitUnit = Regex("$load\\s*(lbs|kg|磅|公斤|千克)\\s*[x×]", RegexOption.IGNORE_CASE)
                .find(current.optString("performance"))?.groupValues?.get(1)
            val referenceUnit = Regex("$load\\s*(lbs|kg|磅|公斤|千克)", RegexOption.IGNORE_CASE).find(notes)?.groupValues?.get(1)
            if (explicitUnit != null && referenceUnit != null && unit(explicitUnit) != unit(referenceUnit)) return@mapNotNull null
            val previous = Regex("上次\\s*(\\d+(?:/\\d+){1,9})").find(notes)?.groupValues?.get(1)
                ?.split('/')?.map { it.toInt() } ?: return@mapNotNull null
            JSONObject().put("exercise", current.optString("exercise")).put("load_notation", parsed.first)
                .put("reported_repetitions", JSONArray(parsed.second)).put("reference_repetitions", JSONArray(previous))
                .put("reported_total_repetitions", parsed.second.sum()).put("reference_total_repetitions", previous.sum())
                .put("comparison_scope", "Same numeric load notation in saved reference, not a strength test; tempo/rest/order and unit equivalence are not established here.")
        }
        return brief.put("workout_comparisons", JSONArray(comparisons))
    }

    /** Only simple same-load repetition notation; bracketed, mixed-load or ambiguous forms stay raw. */
    internal fun repetitions(performance: String, ordinal: Int): Pair<String, List<Int>>? {
        var text = performance.trim().replace('×', 'x').replace('X', 'x')
        if (Regex("(?i)\\bat\\s*\\d|\\bsets?\\b|\\d\\s*组").containsMatchIn(text)) return null
        if (ordinal > 0 && !Regex("^\\d+(?:\\.\\d+)?\\s*(?:lbs|kg|磅|公斤|千克)?\\s*x", RegexOption.IGNORE_CASE).containsMatchIn(text))
            text = text.replaceFirst(Regex("^$ordinal[.、]\\s*"), "")
        if (text.any { it in "()+＋" }) return null
        val head = Regex("^(\\d+(?:\\.\\d+)?)\\s*(?:lbs|kg|磅|公斤|千克)?\\s*x\\s*", RegexOption.IGNORE_CASE).find(text) ?: return null
        val load = head.groupValues[1]
        val repetitions = mutableListOf<Int>()
        val parts = text.split(Regex("[,，、;；]"))
        for ((index, raw) in parts.withIndex()) {
            var part = raw.trim().trimStart('\'').trim()
            if (index == 0) part = part.substring(head.value.length)
            else {
                val repeated = Regex("^(\\d+(?:\\.\\d+)?)\\s*(?:lbs|kg|磅|公斤|千克)?\\s*x\\s*", RegexOption.IGNORE_CASE).find(part)
                if (repeated != null) {
                    if (repeated.groupValues[1].toDouble() != load.toDouble()) return null
                    part = part.substring(repeated.value.length)
                } else part = part.removePrefix("x").trim()
            }
            val counts = Regex("^(\\d+)(?:\\s*x\\s*(\\d+))?(?=\\s|$)").find(part) ?: break
            val reps = counts.groupValues[1].toIntOrNull() ?: return null
            val sets = counts.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 1
            if (reps !in 1..100 || sets !in 1..20 || repetitions.size + sets > 20) return null
            repeat(sets) { repetitions.add(reps) }
        }
        return repetitions.takeIf { it.isNotEmpty() }?.let { load to it }
    }
}
