package com.dtyan.fitdiary.domain

import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.data.db.ExerciseSeed
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RollingStrengthPlanTest {
    private val catalog = ExerciseSeed.EXERCISES.mapIndexed { index, seed ->
        Exercise(id = index + 101L, name = seed.name, muscleGroup = seed.muscleGroup, equipment = seed.equipment)
    }
    private fun key(exercise: Exercise) = ExerciseGuides.movementKey(exercise.name, exercise.equipment)!!
    private fun exercise(wanted: String) = catalog.single { key(it) == wanted }
    private val stations = listOf("triceps_pushdown", "machine_triceps_extension", "seated_dip_press")

    @Test fun nineVisitsVaryByCompletedVisitWithAnAnchorAndThreeDistinctTricepsStations() {
        val visits = (0..8).map { RollingStrengthPlan.visit(it, catalog) }
        val keys = visits.map { visit -> visit.items.map { key(it.exercise) } }
        assertThat(keys.distinct()).hasSize(9)
        keys.chunked(3).forEach { block ->
            assertThat(block.map { it.last() }).containsExactlyElementsIn(stations)
            assertThat(block.flatten().any { it in setOf("seated_leg_curl", "lying_leg_curl", "glute_bridge") }).isTrue()
        }
        listOf("machine_chest_press", "lat_pulldown", "leg_press").forEachIndexed { offset, anchor ->
            listOf(0, 3, 6).forEach { cycle -> assertThat(keys[cycle + offset].first()).isEqualTo(anchor) }
        }
        for (visit in visits) {
            val entries = visit.items.map { it.exercise }
            assertThat(entries).hasSize(5)
            assertThat(entries.map(::key).distinct()).hasSize(entries.size)
            assertThat(entries.map { it.muscleGroup }).contains("Ноги")
            assertThat(visit.items.all { (it.targetSets ?: 0) > 0 && (it.targetReps ?: 0) > 0 }).isTrue()
        }
        assertThat(visits[2].items.last().note).contains("Отжимания на брусьях")
        assertThat(RollingStrengthPlan.visit(9, catalog)).isEqualTo(visits.first())
        assertThat(RollingStrengthPlan.visit(Int.MAX_VALUE, catalog).items).isNotEmpty()
    }

    @Test fun hiddenStationsHaveThreeDifferentSubstitutesEvenWithoutTheMachines() {
        val hidden = stations.map { exercise(it).id }.toSet()
        val replacements = (0..2).map { index ->
            val visit = RollingStrengthPlan.visit(index, catalog, dislikedIds = hidden)
            assertThat(visit.items.map { it.exercise.id }.intersect(hidden)).isEmpty()
            assertThat(visit.items).hasSize(5)
            visit.items.last().exercise
        }
        assertThat(replacements.map(::key)).containsExactly("pushup_narrow", "lying_triceps_extension", "dips").inOrder()
    }

    @Test fun knownAliasPreservesHistoryAndFavoriteFallbackStaysWithinTheMovementRole() {
        val original = exercise("machine_chest_press")
        val imported = original.copy(id = 901, name = "Жим от груди в тренажере", isCustom = true)
        val all = catalog + imported
        val known = RollingStrengthPlan.visit(0, all, usedIds = listOf(imported.id))
        assertThat(known.items.first().exercise).isEqualTo(imported)
        val dumbbell = exercise("dumbbell_bench_press")
        val barbell = exercise("barbell_bench_press")
        val missing = RollingStrengthPlan.visit(0, all, favoriteIds = setOf(barbell.id), dislikedIds = setOf(imported.id))
        assertThat(missing.items.first().exercise).isEqualTo(barbell)
        val archivedFavorite = all.map { if (it.id == barbell.id) it.copy(isArchived = true) else it }
        val fallback = RollingStrengthPlan.visit(0, archivedFavorite, favoriteIds = setOf(barbell.id), dislikedIds = setOf(original.id))
        assertThat(fallback.items.first().exercise).isEqualTo(dumbbell)
        assertThat(fallback.items.first().note).doesNotContain(barbell.name)
        assertThat(fallback.items.first().note).doesNotContain(imported.name)
    }

    @Test fun unrelatedOrInaccessibleCatalogueNeverSubstitutesAnUnwantedExerciseOrInventsIds() {
        val denied = listOf(
            Exercise(701, "Тяга в тренажёре с опорой грудью", "Спина", "Тренажёр"),
            Exercise(702, "Вставание со скамьи", "Ноги", "Своё тело"),
            Exercise(703, "Мёртвый жук", "Пресс", "Своё тело"),
            Exercise(704, "Тяга", "Спина", "Блок"),
        )
        val available = exercise("leg_press")
        val result = RollingStrengthPlan.visit(0, denied + available, favoriteIds = denied.map { it.id }.toSet())
        assertThat(result.items.single().exercise).isEqualTo(available)
        assertThat(RollingStrengthPlan.visit(1, catalog, dislikedIds = catalog.map { it.id }.toSet()).items).isEmpty()
        assertThat(RollingStrengthPlan.visit(2, catalog.map { it.copy(isArchived = true) }).items).isEmpty()
    }
}
