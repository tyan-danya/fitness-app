package com.dtyan.fitdiary.ui.nutrition

import android.media.MediaPlayer
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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

/** Audio stays local; playback never opens a recognizer or a second microphone. */
@Composable
internal fun MealCaptureMedia(state: MealEditorState, mediaStore: MealMediaStore?, actions: MealEditorActions) {
    val enabled = !state.saving && !state.mediaBusy && !state.recording
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.recording) {
            Text("Запись ${audioTime(state.audioDurationMs ?: 0)} / 2:00", style = MaterialTheme.typography.titleMedium)
            FitButton("Остановить запись", actions.onStopRecording, Modifier.fillMaxWidth())
        } else if (state.audioPath != null) {
            MealAudioPlayer(state.audioPath, state.audioDurationMs, mediaStore, enabled && !state.transcribing, actions.onRemoveAudio)
            FitButton(if (state.transcribing) "Отменить расшифровку" else "Расшифровать офлайн",
                if (state.transcribing) actions.onCancelTranscription else actions.onTranscribe,
                Modifier.fillMaxWidth(), kind = FitButtonKind.Plain, enabled = enabled)
        }
        if (state.recording || state.audioPath != null) {
            Text(if (state.transcribing) "Распознаём на телефоне. Можно сохранить приём, не дожидаясь текста."
                else "Голос сохранится как аудио. Расшифровка — по кнопке, если телефон поддерживает её. Расчёт не запускается.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        state.transcriptionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
        state.transcript?.let { text ->
            Text("Распознанный текст", style = MaterialTheme.typography.labelLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
            FitButton("Добавить к описанию", actions.onAppendTranscript, Modifier.fillMaxWidth(),
                kind = FitButtonKind.Outlined, enabled = enabled)
        }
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
        if (state.mediaBusy) Text("Добавляем вложение…", style = MaterialTheme.typography.bodySmall)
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
