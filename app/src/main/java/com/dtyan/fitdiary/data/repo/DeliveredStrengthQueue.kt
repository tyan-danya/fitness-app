package com.dtyan.fitdiary.data.repo

import com.dtyan.fitdiary.data.db.ActivityPlan
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.domain.RollingExercise
import com.dtyan.fitdiary.domain.RollingStrengthPlan
import com.dtyan.fitdiary.domain.RollingVisit
import com.dtyan.fitdiary.export.PlanBundleExchange
import com.dtyan.fitdiary.export.PlanBundlePreview

/** A finite list of prescriptions for this profile. */
internal class DeliveredStrengthQueue(private val plan: PlanBundlePreview) {
    val key: String get() = plan.key

    val isDaily = DailyStrengthDelivery.isDaily(plan)
    val size get() = plan.templates.size

    fun pendingVisits(catalog: List<Exercise>, favoriteIds: Set<Long>, dislikedIds: Set<Long>,
                      usedIds: List<Long>, consumedKeys: Set<String>,
                      ratings: Map<Long, Int> = emptyMap()): List<Pair<String, RollingVisit>> {
        require(isDaily)
        return plan.templates.mapIndexedNotNull { index, session ->
            val id = requireNotNull(DailyStrengthDelivery.sessionId(session.name))
            if (id in consumedKeys) null else id to visit(index, catalog, favoriteIds, dislikedIds, usedIds, ratings)
        }
    }

    fun visit(index: Int, catalog: List<Exercise>, favoriteIds: Set<Long>, dislikedIds: Set<Long>,
              usedIds: List<Long>, ratings: Map<Long, Int> = emptyMap()): RollingVisit {
        val session = plan.templates[index]
        val active = catalog.filterNot { it.isArchived }
        val byName = active.groupBy { TemplateRepository.identity(it.name, it.muscleGroup, it.equipment) }
        val movements = RollingStrengthPlan.availableMovements(catalog, favoriteIds, dislikedIds, usedIds, ratings)
        val history = usedIds.toSet()
        val preferred = compareBy<Exercise>({ -(ratings[it.id] ?: 3) }, { it.id !in favoriteIds }, { it.id !in history }, { it.id })
        val exact = session.exercises.map { entry ->
            val group = byName[TemplateRepository.identity(entry.name, entry.muscleGroup, entry.equipment)].orEmpty()
            val movement = ExerciseGuides.movementKey(entry.name, entry.equipment)
            if (movement != null && movement !in movements || group.any { it.id in dislikedIds || ratings[it.id] == 1 }) null
            else movements[movement] ?: group.minWithOrNull(preferred)
        }
        val reserved = exact.filterNotNull().mapTo(mutableSetOf()) { it.id }
        val used = mutableSetOf<Long>()
        val rows = session.exercises.mapIndexedNotNull { position, entry ->
            val match = exact[position]
            val exercise = match ?: ExerciseGuides.movementKey(entry.name, entry.equipment)?.let { movement ->
                // A substitute has no prescribed load. Never silently swap machine work for bodyweight dips.
                RollingStrengthPlan.alternativeKeys(movement)
                    .filterNot { it == "dips" || it == "dip_assisted" }
                    .mapNotNull(movements::get)
                    .filter { it.id !in used && it.id !in reserved }
                    .maxByOrNull { ratings[it.id] ?: 3 }
            } ?: return@mapIndexedNotNull null
            if (!used.add(exercise.id)) return@mapIndexedNotNull null
            RollingExercise(exercise, entry.targetSets, entry.targetReps,
                if (match != null) entry.note else "Замена для «${entry.name}».")
        }
        return RollingVisit(if (isDaily) DailyStrengthDelivery.displayTitle(session.name) else session.name, rows)
    }

    companion object {
        fun from(plans: List<ActivityPlan>): DeliveredStrengthQueue? {
            DailyStrengthDelivery.latest(plans)?.let { return DeliveredStrengthQueue(it) }
            for (row in plans) {
                val plan = runCatching { PlanBundleExchange.parse(row.documentJson) }.getOrNull() ?: continue
                if (plan.sequentialStrength) return DeliveredStrengthQueue(plan)
            }
            return null
        }
    }
}
