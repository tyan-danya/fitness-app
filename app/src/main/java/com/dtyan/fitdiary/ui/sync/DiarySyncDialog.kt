package com.dtyan.fitdiary.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.data.sync.DiarySync
import com.dtyan.fitdiary.data.sync.PlanDelivery
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.DateFormat
import java.util.Date

@Composable
fun DiarySyncDialog(sync: DiarySync, onDismiss: () -> Unit) {
    val status by sync.store.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    // Deliberately not rememberSaveable: passwords never enter saved instance state.
    var password by remember { mutableStateOf("") }
    var accepted by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reportRefresh by remember { mutableStateOf(0) }
    var showPlans by remember { mutableStateOf(false) }
    val reports = remember(status.reportsVersion, status.busy, status.lastSyncedAt, reportRefresh, status.signedIn) {
        if (!status.signedIn) emptyList() else runCatching {
            Json.parseToJsonElement(sync.store.reportsJson()).jsonObject["reports"]?.jsonArray
                ?.map { it.jsonObject }?.filterNot { PlanDelivery.isDelivery(it["body"]?.jsonPrimitive?.content.orEmpty()) }.orEmpty()
        }.getOrDefault(emptyList())
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("Синхронизация и разборы") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Личный дневник на сервисвмиг.рф", style = MaterialTheme.typography.titleSmall)
                if (!status.signedIn) {
                    Text("Отдельная учётная запись FitDiary. Телефон сохраняет записи без интернета; после подключения отправляет дневник и получает разборы.")
                    OutlinedTextField(username, { username = it }, label = { Text("Логин FitDiary") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !working,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(password, { password = it }, label = { Text("Пароль") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !working,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    Row(verticalAlignment = Alignment.Top) {
                        Checkbox(accepted, { accepted = it }, enabled = !working)
                        Text("Отправлять в мою учётную запись все локальные профили: тренировки, питание, вес, замеры, программы, фото и записи голоса. Доступ к разборам даётся отдельным ключом аналитика.",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
                    }
                    FitButton(if (working) "Подключаем…" else "Подключить и синхронизировать", {
                        working = true; error = null
                        val enteredPassword = password
                        scope.launch {
                            try { sync.login(username, enteredPassword); password = "" }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Не удалось войти" }
                            finally { working = false }
                        }
                    }, enabled = !working && accepted && username.isNotBlank() && password.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(), loading = working)
                } else {
                    Text("Учётная запись: ${status.username}", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Автосинхронизация", modifier = Modifier.weight(1f))
                        Switch(status.enabled, { value ->
                            runCatching { sync.enable(value) }.onFailure { error = it.message }
                        }, enabled = !working)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Только безлимитная сеть", modifier = Modifier.weight(1f))
                        Switch(status.wifiOnly, { value ->
                            runCatching { sync.wifiOnly(value) }.onFailure { error = it.message }
                        }, enabled = !working)
                    }
                    Text(if (status.busy) "Отправляем записи и получаем разборы…" else if (status.lastSyncedAt > 0)
                        "Последняя отправка: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(status.lastSyncedAt))}"
                        else "Первый снимок ещё не отправлен", style = MaterialTheme.typography.bodySmall)
                    FitButton("Синхронизировать сейчас", {
                        error = null; sync.scheduleSoon(immediate = true); reportRefresh++
                    }, modifier = Modifier.fillMaxWidth(), enabled = !status.busy && status.enabled,
                        kind = FitButtonKind.Outlined)
                    Text("Сохраняется зеркало дневника этого телефона. Серверные разборы приходят отдельно и не меняют ваши записи. Автоматических запросов к платной модели нет.", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    FitButton("Планы из аккаунта", { showPlans = true }, modifier = Modifier.fillMaxWidth(), kind = FitButtonKind.Outlined)
                    Text("Разборы", style = MaterialTheme.typography.titleMedium)
                    if (reports.isEmpty()) Text("Пока нет разборов. После синхронизации попросите ассистента проанализировать нужный период.")
                    reports.forEach { report ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(report["title"]?.jsonPrimitive?.content.orEmpty(), style = MaterialTheme.typography.titleSmall)
                                Text(formatReportTime(report["createdAt"]?.jsonPrimitive?.content.orEmpty()), style = MaterialTheme.typography.labelSmall)
                                if (report["isStale"]?.jsonPrimitive?.booleanOrNull == true) {
                                    Text("После этого разбора дневник изменился", style = MaterialTheme.typography.labelSmall)
                                }
                                Text(report["body"]?.jsonPrimitive?.content.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    FitButton("Выйти из учётной записи", {
                        working = true
                        scope.launch {
                            try { sync.logout() }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message ?: "Не удалось выйти" }
                            finally { working = false }
                        }
                    }, kind = FitButtonKind.Plain, enabled = !working && !status.busy)
                }
                (error ?: status.message)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Закрыть") } },
    )
    if (showPlans) AccountPlansDialog(sync, onOpenSync = { showPlans = false }, onDismiss = { showPlans = false })
}
