package com.dtyan.fitdiary.ui.nutrition

import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.domain.MealType
import kotlinx.serialization.json.*

/** Bundle-safe state only; attachments themselves remain in private files. */
internal object MealDraftCodec {
    fun encode(s: MealEditorState): String = buildJsonObject {
        put("draftId", s.draftId); put("owner", s.ownerId); put("day", s.epochDay)
        put("editingId", s.editing?.id); put("timestamp", s.editing?.timestamp)
        put("wasPending", s.editing?.needsEstimate)
        put("originalName", s.editing?.name)
        put("originalPhoto", s.editing?.photoPath)
        put("originalAudio", s.editing?.audioPath)
        put("name", s.name); put("type", s.mealType.name); put("basis", s.basis.name)
        put("serving", s.servingText); put("kcal", s.caloriesText); put("protein", s.proteinText)
        put("fat", s.fatText); put("carbs", s.carbsText); put("later", s.estimateLater)
        put("manual", s.manualExpanded); put("photo", s.photoPath); put("audio", s.audioPath)
        put("duration", s.audioDurationMs); put("recording", s.recording)
        put("transcript", s.transcript)
        put("created", JsonArray(s.createdMedia.map(::JsonPrimitive)))
    }.toString()

    fun decode(raw: String?): MealEditorState? = raw?.let { runCatching {
        val o = Json.parseToJsonElement(it).jsonObject
        fun text(k: String): String? = o[k]?.takeUnless { v -> v == JsonNull }?.jsonPrimitive?.content
        fun long(k: String) = text(k)?.toLongOrNull()
        fun bool(k: String) = text(k) == "true"
        val owner = requireNotNull(long("owner"))
        val day = requireNotNull(long("day"))
        val type = MealType.valueOf(requireNotNull(text("type")))
        MealEditorState(
            editing = long("editingId")?.let { id -> Meal(id, day, requireNotNull(long("timestamp")),
                text("originalName") ?: text("name").orEmpty(), 0, 0.0, 0.0, 0.0,
                needsEstimate = if ("wasPending" in o) bool("wasPending") else bool("later"), athleteId = owner,
                photoPath = if ("originalPhoto" in o) text("originalPhoto") else text("photo"),
                audioPath = if ("originalAudio" in o) text("originalAudio") else text("audio")) },
            name = text("name").orEmpty(), mealType = type, servingText = text("serving").orEmpty(),
            basis = EntryBasis.valueOf(requireNotNull(text("basis"))), caloriesText = text("kcal").orEmpty(),
            proteinText = text("protein").orEmpty(), fatText = text("fat").orEmpty(), carbsText = text("carbs").orEmpty(),
            estimateLater = bool("later"), photoPath = text("photo"), audioPath = text("audio"),
            audioDurationMs = long("duration"), recording = bool("recording"), manualExpanded = bool("manual"),
            draftId = requireNotNull(text("draftId")), ownerId = owner, epochDay = day,
            createdMedia = o["created"]?.jsonArray?.map { v -> v.jsonPrimitive.content }.orEmpty(),
            transcript = text("transcript"),
        )
    }.getOrNull() }
}
