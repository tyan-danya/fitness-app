package com.dtyan.fitdiary.domain

import com.dtyan.fitdiary.data.db.Exercise

data class RollingVisit(val title: String, val items: List<RollingExercise>)

data class RollingExercise(
    val exercise: Exercise,
    val targetSets: Int?,
    val targetReps: Int?,
    val note: String?,
)

/** A new profile can complete these two starter workouts offline. */
object RollingStrengthPlan {
    private val horizontalPress = listOf("machine_chest_press", "dumbbell_bench_press", "barbell_bench_press")
    private val back = listOf("lat_pulldown", "seated_cable_row", "pullup")
    private val quads = listOf("leg_press", "leg_extension", "barbell_squat")
    private val posterior = listOf("seated_leg_curl", "lying_leg_curl", "glute_bridge")
    private val calves = listOf("machine_calf_raise", "supported_calf_raise")
    private val shoulders = listOf("lateral_raise", "machine_lateral_raise", "reverse_pec_fly")
    private val shoulderPress = listOf("seated_dumbbell_press", "standing_barbell_press")
    private val curls = listOf("machine_biceps_curl", "dumbbell_curl", "hammer_curl", "barbell_curl")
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
    private data class StarterVisit(val title: String, val slots: List<Slot>)

    private val starterVisits = listOf(
        StarterVisit("Грудь и ноги", listOf(
            Slot("machine_chest_press", 3, 8),
            Slot("leg_press"),
            Slot("seated_cable_row"),
            Slot("seated_leg_curl"),
            Slot("triceps_pushdown"),
        )),
        StarterVisit("Спина и руки", listOf(
            Slot("lat_pulldown", 3, 8),
            Slot("leg_extension"),
            Slot("seated_dumbbell_press"),
            Slot("machine_biceps_curl"),
            Slot("seated_dip_press"),
        )),
    )

    val size: Int get() = starterVisits.size

    fun visit(
        index: Int,
        catalog: List<Exercise>,
        favoriteIds: Set<Long> = emptySet(),
        dislikedIds: Set<Long> = emptySet(),
        usedIds: List<Long> = emptyList(),
        ratings: Map<Long, Int> = emptyMap(),
    ): RollingVisit? {
        val starter = starterVisits.getOrNull(index) ?: return null
        val available = availableMovements(catalog, favoriteIds, dislikedIds, usedIds, ratings)
        val selected = mutableSetOf<String>()
        val choices = starter.slots.mapNotNull { slot ->
            val candidates = (listOf(slot.key) + alternativeKeys(slot.key)).filter { it in available && it !in selected }
            // Equal ratings keep the starter intact, then prefer old favorites over other backups.
            val key = candidates.minWithOrNull(compareBy<String>(
                { -(ratings[available.getValue(it).id] ?: 3) },
                { it != slot.key },
                { available.getValue(it).id !in favoriteIds },
            )) ?: return@mapNotNull null
            selected += key
            slot to key
        }
        val items = choices.map { (slot, key) ->
            val alternate = (listOf(slot.key) + alternativeKeys(slot.key))
                .distinct().filter { it !in selected }.mapNotNull(available::get)
                .sortedByDescending { ratings[it.id] ?: 3 }.take(2)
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
        return RollingVisit(starter.title, items)
    }

    /** Aliases and imported copies share a movement. Keep the athlete's own logged ID when possible. */
    fun availableMovements(
        catalog: List<Exercise>,
        favoriteIds: Set<Long>,
        dislikedIds: Set<Long>,
        usedIds: List<Long>,
        ratings: Map<Long, Int> = emptyMap(),
    ): Map<String, Exercise> {
        val history = usedIds.toHashSet()
        val preferred = compareBy<Exercise>({ -(ratings[it.id] ?: 3) }, { it.id !in favoriteIds }, { it.id !in history }, { it.isCustom }, { it.id })
        return catalog.mapNotNull { exercise ->
            ExerciseGuides.movementKey(exercise.name, exercise.equipment)?.let { it to exercise }
        }.groupBy({ it.first }, { it.second }).mapNotNull { (key, copies) ->
            if (copies.any { it.id in dislikedIds || ratings[it.id] == 1 }) return@mapNotNull null
            copies.filterNot { it.isArchived }.minWithOrNull(preferred)?.let { key to it }
        }.toMap()
    }
}
