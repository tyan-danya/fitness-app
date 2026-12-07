package com.dtyan.fitdiary.ui.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.export.BackupManager
import com.dtyan.fitdiary.export.BackupRestoreDialog
import androidx.compose.material3.LinearProgressIndicator
import com.dtyan.fitdiary.ui.common.FitCard
import com.dtyan.fitdiary.ui.common.SettingsPage
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun BackupDialog(onDismiss: () -> Unit, onRestored: () -> Unit, profileName: String, onExport: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val manager = container.backupManager
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<BackupManager.BackupPreview?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true; error = null
            try { preview = manager.inspectBackup(uri) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Не удалось прочитать копию" }
            finally { busy = false }
        }
    }

    val selected = preview
    if (selected != null) {
        BackupRestoreDialog(selected, busy, onConfirm = {
            scope.launch {
                busy = true; error = null
                try {
                    container.diarySync.restoreLocally { manager.restoreBackup(selected) }
                    container.profiles.refreshSelection()
                    preview = null
                    onRestored()
                    onDismiss()
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    manager.discard(selected)
                    preview = null
                    error = "Восстановление не выполнено: ${e.message ?: "ошибка"}. Предыдущая копия доступна для отката."
                } finally { busy = false }
            }
        }, onDismiss = { manager.discard(selected); preview = null })
    } else {
        SettingsPage("Копия и экспорт", onBack = { if (!busy) onDismiss() }) {
            FitCard {
                Text("Все участники", style = MaterialTheme.typography.labelMedium)
                Text("Полная копия дневника", style = MaterialTheme.typography.titleLarge)
                Text("Тренировки, питание, замеры, цели, программы, фото и записи голоса входят в ZIP. Пароли и ключи остаются на устройстве.",
                    style = MaterialTheme.typography.bodyMedium)
                Text("Сохраните незавершённый замер секундомера перед созданием копии.", style = MaterialTheme.typography.bodySmall)
                FitButton("Сохранить копию", {
                    scope.launch {
                        busy = true; error = null
                        try { context.startActivity(manager.createBackup()) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Не удалось сохранить копию" }
                        finally { busy = false }
                    }
                }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Backup, enabled = !busy)
                FitButton("Восстановить из файла", {
                    error = null; launcher.launch(arrayOf("application/zip", "application/octet-stream"))
                }, Modifier.fillMaxWidth(), kind = FitButtonKind.Outlined, icon = Icons.Rounded.Restore, enabled = !busy)
                if (manager.hasRecoveryCopy()) FitButton("Вернуть предыдущий дневник", {
                    scope.launch {
                        busy = true; error = null
                        try { preview = manager.recoveryPreview() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Не удалось открыть предыдущую копию" }
                        finally { busy = false }
                    }
                }, Modifier.fillMaxWidth(), kind = FitButtonKind.Plain, enabled = !busy)
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            FitCard {
                Text("Только профиль «$profileName»", style = MaterialTheme.typography.labelMedium)
                Text("Экспорт записей", style = MaterialTheme.typography.titleLarge)
                Text("JSON для анализа или CSV для таблицы.", style = MaterialTheme.typography.bodyMedium)
                FitButton("Выбрать формат", onExport, Modifier.fillMaxWidth(), kind = FitButtonKind.Outlined, enabled = !busy)
            }
        }
    }
}
