package com.dtyan.fitdiary.ui.nutrition

import android.media.MediaPlayer
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.FitButtonRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun audioTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun MealVoiceCapture(state: MealEditorState, mediaStore: MealMediaStore?, actions: MealEditorActions,
                             offlineAvailable: Boolean, onlineAvailable: Boolean) {
    val enabled = !state.saving && !state.mediaBusy
    var askOnline by rememberSaveable(state.draftId) { mutableStateOf(false) }
    if (askOnline) AlertDialog(
        onDismissRequest = { askOnline = false },
        title = { Text("Расшифровать онлайн?") },
        text = { Text("Системная служба распознавания Android может передать эту аудиозапись своему поставщику для получения текста.") },
        confirmButton = { TextButton(onClick = { askOnline = false; actions.onTranscribeOnline() }) { Text("Расшифровать") } },
        dismissButton = { TextButton(onClick = { askOnline = false }) { Text("Отмена") } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.recording) {
            Surface(color = Color(0xff193a30), contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if ((state.audioDurationMs ?: 0L) > 0) "Идёт запись" else "Открываем микрофон…",
                            style = MaterialTheme.typography.titleMedium)
                        Text(audioTime(state.audioDurationMs ?: 0L), style = MaterialTheme.typography.titleMedium)
                    }
                    Waveform(state.soundLevels)
                    FitButton("Остановить запись", actions.onStopRecording, Modifier.fillMaxWidth())
                }
            }
        } else if (state.audioPath != null) {
            MealAudioPlayer(state.audioPath, state.audioDurationMs, mediaStore, enabled && !state.transcribing, actions.onRemoveAudio)
            if (state.transcribing) {
                Text(if (state.onlineTranscription) "Служба Android расшифровывает запись…" else "Расшифровываем на телефоне…",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                FitButton("Отменить расшифровку", actions.onCancelTranscription, Modifier.fillMaxWidth(), kind = FitButtonKind.Plain)
            } else {
                FitButtonRow(minWidthForRow = 360.dp,
                    first = { modifier -> FitButton("Расшифровать офлайн", actions.onTranscribe, modifier,
                        kind = FitButtonKind.Outlined, enabled = enabled && offlineAvailable) },
                    second = { modifier -> FitButton("Расшифровать онлайн", { askOnline = true }, modifier,
                        kind = FitButtonKind.Outlined, enabled = enabled && onlineAvailable) })
                val unavailable = when {
                    !offlineAvailable && !onlineAvailable -> "Этот телефон не предоставляет службу расшифровки готовых записей."
                    !offlineAvailable -> "Локальное распознавание на этом телефоне недоступно."
                    !onlineAvailable -> "Системная служба онлайн-распознавания недоступна."
                    else -> null
                }
                unavailable?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Text("Аудио можно сохранить без расшифровки.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            FitButton("Записать голос", actions.onRecord,
                Modifier.fillMaxWidth().semantics { contentDescription = "Записать голосовое описание еды" },
                icon = Icons.Rounded.Mic, enabled = enabled)
        }
        state.transcriptionMessage?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        }
        state.transcript?.let { text ->
            Text("Распознанный текст", style = MaterialTheme.typography.labelLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            FitButton("Добавить к описанию", actions.onAppendTranscript, Modifier.fillMaxWidth(),
                kind = FitButtonKind.Outlined, enabled = enabled)
        }
    }
}

@Composable
private fun Waveform(levels: List<Float>) {
    Canvas(Modifier.fillMaxWidth().height(46.dp).semantics { contentDescription = "Уровень звука микрофона" }) {
        val count = 32
        val step = size.width / count
        val mid = size.height / 2
        for (index in 0 until count) {
            val x = (index + 0.5f) * step
            val value = levels.getOrNull(index - (count - levels.size)) ?: 0f
            val height = maxOf(1.dp.toPx(), value * (mid - 2.dp.toPx()))
            drawLine(Color(0xffc8f38c), Offset(x, mid - height), Offset(x, mid + height),
                strokeWidth = minOf(4.dp.toPx(), step * 0.5f), cap = StrokeCap.Round)
        }
    }
}

@Composable
internal fun MealPhotoCapture(state: MealEditorState, mediaStore: MealMediaStore?, actions: MealEditorActions) {
    val enabled = !state.saving && !state.mediaBusy && !state.recording
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.photoPath != null) {
            MealPhotoPreview(state.photoPath, mediaStore)
            FitButton("Убрать фото", actions.onRemovePhoto, Modifier.fillMaxWidth(),
                kind = FitButtonKind.Plain, enabled = enabled)
        } else if (!state.recording) {
            FitButtonRow(minWidthForRow = 320.dp,
                first = { modifier -> FitButton("Снять фото", actions.onPhotoCamera, modifier,
                    kind = FitButtonKind.Outlined, enabled = enabled) },
                second = { modifier -> FitButton("Из галереи", actions.onPhotoGallery, modifier,
                    kind = FitButtonKind.Plain, enabled = enabled) })
        }
        if (state.mediaBusy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Добавляем вложение…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MealPhotoPreview(path: String, store: MealMediaStore?) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, store) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val file = requireNotNull(store).fileFor(path)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 600) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
        failed = bitmap == null
    }
    val image = bitmap
    if (image != null) Image(image, contentDescription = "Фото еды", contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp))
    else Text(if (failed) "Не удалось открыть фото" else "Загружаем фото…", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun MealAudioPlayer(path: String, durationMs: Long?, store: MealMediaStore?, enabled: Boolean, onRemove: () -> Unit) {
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun release() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playing = false
    }
    DisposableEffect(path, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) release() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); release() }
    }
    LaunchedEffect(enabled) { if (!enabled) release() }
    Text("Голосовое описание · ${audioTime(durationMs ?: 0)}", style = MaterialTheme.typography.labelLarge)
    FitButtonRow(minWidthForRow = 320.dp,
        first = { modifier -> FitButton(if (playing) "Остановить" else "Прослушать", {
            if (playing) release() else {
                error = null
                val next = MediaPlayer()
                try {
                    next.setDataSource(requireNotNull(store).fileFor(path).path)
                    next.setOnCompletionListener { release() }
                    next.setOnErrorListener { _, _, _ -> error = "Не удалось воспроизвести запись"; release(); true }
                    next.prepare()
                    player = next
                    next.start()
                    playing = true
                } catch (_: Exception) {
                    next.release()
                    error = "Не удалось открыть аудиозапись"
                }
            }
        }, modifier, kind = FitButtonKind.Outlined, enabled = enabled) },
        second = { modifier -> FitButton("Убрать аудио", { release(); onRemove() }, modifier,
            kind = FitButtonKind.Plain, enabled = enabled) })
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}
