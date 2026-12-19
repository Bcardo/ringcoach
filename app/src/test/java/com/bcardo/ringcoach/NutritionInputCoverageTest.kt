package com.bcardo.ringcoach

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class NutritionInputCoverageTest {
    private fun job(text: String) = PendingNutrition(LocalDate.of(2026, 6, 1), "next", "", text, true,
        NutritionTurn("next", text, listOf("image"), 1, null, null, "pending"))
    private fun food(name: String, portion: String, assumptions: List<String> = emptyList()) = FoodFact("next:$name", portion,
        listOf("next"), MealEstimate(name, MEAL_FIELDS.associateWith { 10.0 }, assumptions, emptyList()))
    private fun state(vararg foods: FoodFact) = NutritionExtraction(NUTRITION_FIELDS.associateWith {
        NutritionValue(null, "missing", "") }, "partial_day", "", emptyList(), foodItems = foods.toList())
    private fun rejects(code: String, block: () -> Unit) {
        try { block(); fail("Semantic omission accepted") }
        catch (e: NutritionValidationException) { assertEquals(code, e.code) }
    }

    @Test fun quantifiedFoodsSurviveCookingModifiersAndEitherWordOrder() {
        val mentions = NutritionInputCoverage.mentions("2个去皮空气炸锅鸡腿，扇贝5只，25g蛋白粉")
        assertEquals(listOf("鸡腿", "扇贝", "蛋白粉"), mentions.map { it.name })
        assertEquals(listOf(2.0, 5.0, 25.0), mentions.map { it.amount })
    }

    @Test fun completePhotoEstimateCannotOmitExplicitTextFoods() {
        rejects("reported_food_omitted") {
            NutritionInputCoverage.validate(job("照片，2个鸡腿，扇贝5只"), state(food("照片餐食", "一碗")))
        }
        rejects("reported_food_omitted") {
            NutritionInputCoverage.validate(job("2个鸡腿，扇贝5只"), state(food("鸡腿", "2个鸡腿"), food("扇贝", "2只扇贝")))
        }
    }

    @Test fun mentioningFoodsWhileExplicitlyIgnoringThemDoesNotCountAsCoverage() {
        rejects("reported_food_excluded") {
            NutritionInputCoverage.validate(job("2个鸡腿，扇贝5只"), state(
                food("鸡腿和扇贝", "2个鸡腿，5只扇贝，或照片整碗", listOf("忽略文字中的鸡腿和扇贝"))))
        }
    }

    @Test fun additiveFoodsAndProteinPowderCanBeRepresentedIndependently() {
        val input = "照片，2个去皮空气炸锅鸡腿，扇贝5只，25g蛋白粉"
        NutritionInputCoverage.validate(job(input), state(food("照片餐食", "一碗"), food("鸡腿", "2个（去皮后可食部另行估算）"),
            food("扇贝", "5个扇贝"), food("蛋白粉", "25克蛋白粉")))
    }

    @Test fun skippedAndPlannedFoodsAreNotRequiredAsIntake() {
        assertTrue(NutritionInputCoverage.mentions("没吃2个鸡腿，明天准备25g蛋白粉").isEmpty())
        NutritionInputCoverage.validate(job("没吃2个鸡腿，明天准备25g蛋白粉"), state())
    }

    @Test fun localProteinNumberCannotBecomeReportedAggregateForAListOfFoods() {
        val foods = arrayOf(food("鸡腿", "2个鸡腿"), food("扇贝", "5只扇贝"))
        val result = state(*foods).let { it.copy(values = it.values + ("protein_grams" to NutritionValue(25.0, "reported", "25g蛋白质"))) }
        rejects("nutrient_scope_unresolved") {
            NutritionInputCoverage.validate(job("2个鸡腿，扇贝5只，25g蛋白质"), result)
        }
        NutritionInputCoverage.validate(job("2个鸡腿，扇贝5只，总共25g蛋白质"), result)
    }
}
