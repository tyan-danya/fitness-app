package com.dtyan.fitdiary.ui.nutrition

import com.dtyan.fitdiary.data.SettingsStore

internal data class PlanNutritionGoals(val calories: Int, val proteinG: Int, val fatG: Int, val carbsG: Int) {
    fun matches(settings: SettingsStore.Settings): Boolean =
        calories == settings.calorieGoal && proteinG == settings.proteinGoalG &&
            fatG == settings.fatGoalG && carbsG == settings.carbGoalG

    companion object {
        private const val PREFIX = "Цели питания на день"
        private val goalLine = Regex(
            """$PREFIX — ([1-9][0-9]{0,4}) ккал, белки ([1-9][0-9]{0,3}) г, жиры ([1-9][0-9]{0,3}) г, углеводы ([1-9][0-9]{0,3}) г\.""",
        )

        /** Only an unambiguous, complete goal line can be copied into the form. */
        fun fromOverview(overview: String): PlanNutritionGoals? {
            val line = overview.lineSequence().map { it.trim() }.singleOrNull { it.startsWith(PREFIX) } ?: return null
            val (calories, protein, fat, carbs) = goalLine.matchEntire(line)?.destructured ?: return null
            return PlanNutritionGoals(calories.toInt(), protein.toInt(), fat.toInt(), carbs.toInt())
                .takeIf { it.calories <= 10_000 && it.proteinG <= 1_000 && it.fatG <= 1_000 && it.carbsG <= 1_000 }
        }
    }
}
