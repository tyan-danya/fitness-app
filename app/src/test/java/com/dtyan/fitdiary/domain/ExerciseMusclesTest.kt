package com.dtyan.fitdiary.domain

import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.domain.Muscle.*
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ExerciseMusclesTest {
    @Test fun everySpecificGuideHasDisjointMuscleRolesAndAllRegionsAreUsed() {
        val used = mutableSetOf<Muscle>()
        ExerciseGuides.all.forEach { guide ->
            val profile = requireNotNull(ExerciseMuscles.forGuide(guide)) { guide.key }
            assertThat(profile.primary).isNotEmpty()
            assertThat(profile.primary.intersect(profile.secondary)).isEmpty()
            used += profile.primary
            used += profile.secondary
        }
        assertThat(used).containsExactlyElementsIn(Muscle.entries)
    }

    @Test fun pressesRaisesAndPullsDistinguishShoulderHeadsAndArmMuscles() {
        val press = muscles("Жим гантелей сидя", "Гантели")
        assertThat(press.primary).containsExactly(FRONT_DELT, SIDE_DELT)
        assertThat(press.secondary).contains(TRICEPS)
        assertThat(press.primary + press.secondary).containsNoneOf(LATS, REAR_DELT)
        assertThat(muscles("Махи гантелями в стороны", "Гантели").primary).containsExactly(SIDE_DELT)
        assertThat(muscles("Обратная бабочка", "Тренажёр").primary).containsExactly(REAR_DELT)
        val facePull = muscles("Тяга каната к лицу", "Блок")
        assertThat(facePull.primary).contains(REAR_DELT)
        assertThat(facePull.secondary).contains(ROTATOR_CUFF)
    }

    @Test fun queueLegMovementsHaveSpecificProfilesEvenForExistingCustomRows() {
        assertThat(muscles("Гакк-присед в тренажёре", "Тренажёр").primary).containsExactly(QUADS)
        assertThat(muscles("Разведение бёдер сидя", "Тренажёр").primary).containsExactly(GLUTE_MED_MIN)
        assertThat(muscles("Сгибание ног в тренажёре сидя", "Тренажёр").primary).containsExactly(HAMSTRINGS)
        assertThat(muscles("Разгибание ног", "Тренажёр").primary).containsExactly(QUADS)
    }

    @Test fun namesAndEquipmentResolveWithoutGuessingFromTheRecordedMuscleGroup() {
        val oldName = muscles("БИЦЕПС-ТРЕНАЖЕР", "Тренажёр")
        assertThat(oldName).isEqualTo(muscles("Сгибание рук в тренажёре", "Тренажёр"))
        listOf("Моё упражнение" to "Тренажёр", "плечи" to "Тренажёр",
            "Жим гантелей сидя" to "Штанга").forEach { (name, equipment) ->
            val custom = Exercise(id = 98, name = name, equipment = equipment, muscleGroup = "Плечи", isCustom = true)
            assertThat(ExerciseMuscles.forGuide(ExerciseGuides.forExercise(custom))).isNull()
        }
    }

    private fun muscles(name: String, equipment: String): MuscleProfile {
        val saved = Exercise(id = 99, name = name, equipment = equipment, muscleGroup = "Другое", isCustom = true)
        return requireNotNull(ExerciseMuscles.forGuide(ExerciseGuides.forExercise(saved))) { name }
    }
}
