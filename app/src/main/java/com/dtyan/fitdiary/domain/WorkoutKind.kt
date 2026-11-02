package com.dtyan.fitdiary.domain

/** User-selected session type; the clock never classifies a historical workout. */
enum class WorkoutKind { STRENGTH, MORNING }

val WorkoutKind.title: String
    get() = when (this) {
        WorkoutKind.STRENGTH -> "Основная силовая"
        WorkoutKind.MORNING -> "Утреннее занятие"
    }
