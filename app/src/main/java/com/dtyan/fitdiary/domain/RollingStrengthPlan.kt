package com.dtyan.fitdiary.domain

import com.dtyan.fitdiary.data.db.Exercise

data class RollingVisit(val title: String, val items: List<RollingExercise>)

data class RollingExercise(
    val exercise: Exercise,
    val targetSets: Int?,
    val targetReps: Int?,
    val note: String?,
)

/** A repeating nine-visit block. Only completed visits determine the position in the block. */
object RollingStrengthPlan {
    private val horizontalPress = listOf("machine_chest_press", "dumbbell_bench_press", "barbell_bench_press")
    private val back = listOf("lat_pulldown", "seated_cable_row", "pullup")
    private val quads = listOf("leg_press", "leg_extension", "barbell_squat")
    private val posterior = listOf("seated_leg_curl", "lying_leg_curl", "glute_bridge")
    private val calves = listOf("machine_calf_raise", "supported_calf_raise")
    private val shoulders = listOf("lateral_raise", "machine_lateral_raise", "reverse_pec_fly")
    private val shoulderPress = listOf("seated_dumbbell_press", "standing_barbell_press")
    private val curls = listOf("machine_biceps_curl", "dumbbell_curl", "hammer_curl", "barbell_curl")
    private val triceps = listOf("triceps_pushdown", "machine_triceps_extension", "seated_dip_press")
    private val alternatives = buildMap {
        listOf(horizontalPress, back, quads, posterior, calves, shoulders, shoulderPress, curls).forEach { group ->
            group.forEach { key -> put(key, group - key) }
        }
        put("triceps_pushdown", listOf("machine_triceps_extension", "pushup_narrow", "lying_triceps_extension", "seated_dip_press", "dips"))
        put("machine_triceps_extension", listOf("lying_triceps_extension", "triceps_pushdown", "dip_assisted", "dips"))
        put("seated_dip_press", listOf("dips", "dip_assisted", "triceps_pushdown", "machine_triceps_extension"))
        put("lying_triceps_extension", listOf("machine_triceps_extension", "triceps_pushdown", "seated_dip_press"))
        put("dips", listOf("dip_assisted", "seated_dip_press", "triceps_pushdown"))
        put("dip_assisted", listOf("seated_dip_press", "dips", "triceps_pushdown"))
        put("pushup_narrow", listOf("triceps_pushdown", "machine_triceps_extension", "dips"))
    }

    /** Same training role, in suggested order. Each key represents a separately logged movement. */
    fun alternativeKeys(movementKey: String): List<String> = alternatives[movementKey].orEmpty()

    private data class Slot(val key: String, val sets: Int = 2, val reps: Int = 10)

    fun visit(
        index: Int,
        catalog: List<Exercise>,
        favoriteIds: Set<Long> = emptySet(),
        dislikedIds: Set<Long> = emptySet(),
        usedIds: List<Long> = emptyList(),
    ): RollingVisit {
        require(index >= 0)
        val day = index % 3
        val round = index / 3 % 3
        val title = listOf("Грудь и ноги", "Спина и руки", "Ноги и плечи")[day]
        val slots = when (day) {
            0 -> listOf(
                Slot("machine_chest_press", 3, 8),
                Slot(listOf("leg_press", "leg_extension", "leg_press")[round]),
                Slot(listOf("seated_cable_row", "lat_pulldown", "seated_cable_row")[round]),
                Slot(posterior[round]),
            )
            1 -> listOf(
                Slot("lat_pulldown", 3, 8),
                Slot(listOf("lying_leg_curl", "glute_bridge", "seated_leg_curl")[round]),
                Slot(listOf("dumbbell_bench_press", "machine_chest_press", "barbell_bench_press")[round]),
                Slot(curls[round]),
            )
            else -> listOf(
                Slot("leg_press", 3, 8),
                Slot("seated_dumbbell_press", 2, 8),
                Slot(listOf("seated_cable_row", "lat_pulldown", "seated_cable_row")[round]),
                Slot(listOf("machine_calf_raise", "machine_lateral_raise", "reverse_pec_fly")[round], 2, 12),
            )
        } + Slot(triceps[(day + round) % triceps.size])

        val available = availableMovements(catalog, favoriteIds, dislikedIds, usedIds)
        val selected = mutableSetOf<String>()
        val choices = slots.mapNotNull { slot ->
            val candidates = (listOf(slot.key) + alternativeKeys(slot.key)).filter { it in available && it !in selected }
            val key = candidates.firstOrNull { it == slot.key }
                ?: candidates.firstOrNull { available.getValue(it).id in favoriteIds }
                ?: candidates.firstOrNull()
                ?: return@mapNotNull null
            selected += key
            slot to key
        }
        val items = choices.map { (slot, key) ->
            val alternate = (listOf(slot.key) + alternativeKeys(slot.key))
                .distinct().filter { it !in selected }.mapNotNull(available::get).take(2)
            val note = buildString {
                append(when {
                    key == "dip_assisted" -> "Увеличение противовеса облегчает движение."
                    key == "dips" || key == "pullup" -> "Подберите число повторов с запасом сил."
                    slot.sets == 3 -> "Сравнивайте подходы на том же тренажёре или снаряде. Если два занятия подряд все повторы даются с запасом, можно немного увеличить вес."
                    else -> "Подберите нагрузку так, чтобы в конце подхода оставалось два повтора в запасе."
                })
                if (alternate.isNotEmpty()) {
                    append(" Можно заменить на ")
                    append(alternate.joinToString(" или ") { "«${it.name}»" })
                    append(".")
                }
            }
            val reps = if (key == "dips" || key == "pullup") 6 else slot.reps
            RollingExercise(available.getValue(key), slot.sets, reps, note)
        }
        return RollingVisit(title, items)
    }

    /** Aliases and imported copies share a movement. Keep the athlete's own logged ID when possible. */
    fun availableMovements(
        catalog: List<Exercise>,
        favoriteIds: Set<Long>,
        dislikedIds: Set<Long>,
        usedIds: List<Long>,
    ): Map<String, Exercise> {
        val history = usedIds.toHashSet()
        val preferred = compareBy<Exercise>({ it.id !in favoriteIds }, { it.id !in history }, { it.isCustom }, { it.id })
        return catalog.mapNotNull { exercise ->
            ExerciseGuides.movementKey(exercise.name, exercise.equipment)?.let { it to exercise }
        }.groupBy({ it.first }, { it.second }).mapNotNull { (key, copies) ->
            if (copies.any { it.id in dislikedIds }) return@mapNotNull null
            copies.filterNot { it.isArchived }.minWithOrNull(preferred)?.let { key to it }
        }.toMap()
    }
}
