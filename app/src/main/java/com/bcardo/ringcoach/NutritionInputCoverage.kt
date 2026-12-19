package com.bcardo.ringcoach

import org.json.JSONArray
import org.json.JSONObject

/** A finite check on explicit current-input foods, not an inference of unseen ingredients or nutrients. */
internal object NutritionInputCoverage {
    private val names = listOf("鸡腿", "鸡翅", "鸡胸", "带子|扇贝", "鸡蛋|鸡卵", "蛋白粉|乳清粉", "虾仁|红虾")
    private val food = names.joinToString("|")
    private val quantity = "[0-9]+(?:\\.[0-9]+)?"
    private val unit = "千克|公斤|毫升|kg|ml|克|g|个|只|枚|块|勺"
    private val preparation = "(?:去皮|带皮|空气炸锅|空气炸|水煮|煎|烤|炸|蒸|熟|生|大|小|中等|的|\\s)*"
    private val before = Regex("($quantity)\\s*($unit)\\s*$preparation($food)", RegexOption.IGNORE_CASE)
    private val after = Regex("($food)\\s*($quantity)\\s*($unit)", RegexOption.IGNORE_CASE)
    private val nonIntake = Regex("没吃|未吃|不吃|没喝|未喝|不喝|计划|准备|打算|明天|如果|假如|取消|不是|而非|而不是")
    private val alternative = Regex("或者|二选一|任选|或照片|或图片|或图中")
    private val excluded = Regex("忽略|不计入|未计入|不纳入|不计算|排除")

    data class Mention(val name: String, val amount: Double, val unit: String, val evidence: String) {
        val aliases: List<String> get() = names.single { name in it.split('|') }.split('|')
        fun sameQuantity(amount: Double, unit: String): Boolean {
            fun normalized(value: String) = when (value.lowercase()) {
                "个", "只", "枚" -> "count"
                "g", "克" -> "g"
                else -> value.lowercase()
            }
            return this.amount == amount && normalized(this.unit) == normalized(unit)
        }
    }

    fun mentions(input: String): List<Mention> = input.split(Regex("[，,；;。\\n]"))
        .filter { !nonIntake.containsMatchIn(it) }.flatMap { clause ->
            val first = before.findAll(clause).map { Mention(it.groupValues[3], it.groupValues[1].toDouble(), it.groupValues[2], it.value) }
            val second = after.findAll(clause).map { Mention(it.groupValues[1], it.groupValues[2].toDouble(), it.groupValues[3], it.value) }
            (first + second).toList()
        }.distinctBy { Triple(it.aliases.first(), it.amount, it.unit) }

    fun toJson(input: String) = JSONArray(mentions(input).map { mention ->
        JSONObject().put("food", mention.name).put("amount", mention.amount).put("unit", mention.unit)
            .put("evidence", mention.evidence)
    })

    fun hasQuantity(text: String, amount: Double, expectedUnit: String): Boolean =
        Regex("($quantity)\\s*($unit)", RegexOption.IGNORE_CASE).findAll(text).any {
            Mention(names.first(), it.groupValues[1].toDouble(), it.groupValues[2], it.value).sameQuantity(amount, expectedUnit)
        }

    fun validate(job: PendingNutrition, result: NutritionExtraction) {
        val input = job.turn?.input ?: return
        val explicit = mentions(input)
        for (mention in explicit) {
            val candidates = result.foodItems.filter { fact ->
                mention.aliases.any { it in fact.estimate.description || it in fact.portion }
            }
            if (candidates.none { fact -> hasQuantity(fact.portion, mention.amount, mention.unit) ||
                    mentions(fact.estimate.description).any { it.aliases.first() == mention.aliases.first() && it.sameQuantity(mention.amount, mention.unit) }
                }) throw NutritionValidationException("reported_food_omitted")
            if (candidates.any { fact ->
                    val notes = (fact.estimate.assumptions + result.assumptions).joinToString("；")
                    notes.split(Regex("[；;。\\n]")).any { sentence ->
                        excluded.containsMatchIn(sentence) && mention.aliases.any { it in sentence }
                    } || (alternative.containsMatchIn(fact.portion) && !alternative.containsMatchIn(input))
                }) throw NutritionValidationException("reported_food_excluded")
        }
        // A comma-separated nutrient entry is not evidence of a whole-meal/day total.
        // Do not lock its value onto the aggregate when other quantified protein foods are listed.
        val protein = result.values.getValue("protein_grams")
        val wholeProtein = Regex("(?:总共|总计|合计|全天|一共|总蛋白|整餐).{0,12}(?:蛋白|protein)|(?:蛋白质?|protein).{0,8}(?:总共|总计|合计|一共)", RegexOption.IGNORE_CASE)
        if (explicit.map { it.aliases.first() }.distinct().size >= 2 && protein.kind == "reported" &&
            Regex("(?:$quantity\\s*(?:g|克)\\s*蛋白质|蛋白质\\s*$quantity\\s*(?:g|克))", RegexOption.IGNORE_CASE).containsMatchIn(input) &&
            !wholeProtein.containsMatchIn(input)) throw NutritionValidationException("nutrient_scope_unresolved")
    }
}
