package com.dtyan.fitdiary.domain

/** Явная оценка действует вместо старой отметки. Сброс звёзд возвращает прежнюю отметку. */
object ExercisePreferences {
    fun effectiveFavorites(raw: Set<Long>, ratings: Map<Long, Int>): Set<Long> =
        effectiveIds(raw, ratings, 5)

    fun effectiveDislikes(raw: Set<Long>, ratings: Map<Long, Int>): Set<Long> =
        effectiveIds(raw, ratings, 1)

    private fun effectiveIds(raw: Set<Long>, ratings: Map<Long, Int>, stars: Int): Set<Long> = buildSet {
        raw.filterTo(this) { it !in ratings || ratings[it] == stars }
        ratings.forEach { (id, value) -> if (value == stars) add(id) }
    }
}
