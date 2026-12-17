package com.dtyan.fitdiary.domain

/** Display only an explicitly prescribed first line, never a historical weight from the guide. */
internal fun String?.prescribedLoad(): String? =
    this?.lineSequence()?.firstOrNull()?.trim()?.takeIf { line ->
        listOf("Цель — ", "После допуска врача — ").any { line.startsWith(it) && line.length > it.length }
    }

internal fun String?.guidanceAfterLoad(): String? =
    if (prescribedLoad() == null) this?.takeIf { it.isNotBlank() }
    else this?.lineSequence()?.drop(1)?.joinToString("\n")?.trim()?.takeIf { it.isNotBlank() }
