package com.dtyan.fitdiary.ui.nutrition

import com.dtyan.fitdiary.data.SettingsStore
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlanNutritionGoalsTest {
    private val line = "Цели питания на день — 2355 ккал, белки 175 г, жиры 75 г, углеводы 245 г."

    @Test fun readsOnlyTheCompleteLineAndComparesAllFourGoals() {
        val goals = requireNotNull(PlanNutritionGoals.fromOverview("Обзор плана\r\n  $line  \r\nСовет на сегодня."))
        assertThat(goals).isEqualTo(PlanNutritionGoals(2355, 175, 75, 245))
        val settings = SettingsStore.Settings(calorieGoal = 2355, proteinGoalG = 175, fatGoalG = 75, carbGoalG = 245)
        assertThat(goals.matches(settings)).isTrue()
        assertThat(goals.matches(settings.copy(calorieGoal = 2222))).isFalse()
        assertThat(goals.matches(settings.copy(proteinGoalG = 171))).isFalse()
        assertThat(goals.matches(settings.copy(fatGoalG = 77))).isFalse()
        assertThat(goals.matches(settings.copy(carbGoalG = 240))).isFalse()
    }

    @Test fun ambiguousPartialOrInvalidGoalsProduceNoOffer() {
        listOf(
            "Вчера съедено 2000 ккал.", "Пример. $line", "$line\n$line", line.substringBefore(", углеводы"),
            line.replace("2355", "999999999999"), line.replace("2355", "10001"),
            line.replace("175", "0"), line.replace("75 г,", "-55 г,"), line.replace("245", "245.5"),
            line.replace("245", "1001"), line.replace("белки", "жиры"),
        ).forEach { assertThat(PlanNutritionGoals.fromOverview(it)).isNull() }
    }
}
