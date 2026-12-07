package com.dtyan.fitdiary.ui.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.repo.PlanBundleRepository
import com.dtyan.fitdiary.data.sync.*
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.templates.PlanContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.text.DateFormat
import java.time.Instant
import java.util.Date

internal fun formatReportTime(value: String): String = runCatching {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date.from(Instant.parse(value)))
}.getOrDefault(value)

internal data class AccountPlanCard(val report: JsonObject, val delivery: DeliveredPlan?, val error: String?)
internal data class AccountPlanCards(val cards: List<AccountPlanCard> = emptyList(), val truncated: Boolean = false)

@Composable
internal fun rememberAccountPlanCards(sync: DiarySync): State<AccountPlanCards> {
    val status by sync.store.status.collectAsStateWithLifecycle()
    return produceState(AccountPlanCards(), sync, status.reportsVersion, status.signedIn, status.username) {
        value = if (!status.signedIn) AccountPlanCards() else withContext(Dispatchers.IO) {
            val session = sync.store.session()
            val cache = sync.store.planReports(session)
            val cards = cache.reports.map { row ->
                val parsed = runCatching { PlanDelivery.parse(row["body"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
                AccountPlanCard(row, parsed.getOrNull(), parsed.exceptionOrNull()?.message)
            }
            if (session != null && sync.store.isCurrent(session)) AccountPlanCards(cards, cache.truncated) else AccountPlanCards()
        }
    }
}

@Composable
fun AccountPlansDialog(sync: DiarySync, onOpenSync: () -> Unit, onDismiss: () -> Unit) {
    val container = LocalContext.current.appContainer
    val status by sync.store.status.collectAsStateWithLifecycle()
    val ownerId by container.profiles.activeId.collectAsStateWithLifecycle()
    val displaySession = remember(status.signedIn, status.username, status.reportsVersion) { sync.store.session() }
    val profiles by container.profiles.allProfiles.collectAsStateWithLifecycle(emptyList())
    val plans = remember(container) { PlanBundleRepository(container.database, container.templateRepository, container.activityRepository) }
    val schedules by remember(ownerId) { plans.observePlans(ownerId) }.collectAsStateWithLifecycle(emptyList())
    val imported = remember(schedules) { schedules.map { it.planKey }.toSet() }
    val deliveries by rememberAccountPlanCards(sync)
    val importer = remember(container, sync) {
        AccountPlanImporter(container.database, plans, sync.store, { container.settings.diaryId }, { container.profiles.activeId.value })
    }
    val scope = rememberCoroutineScope()
    var applyingId by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (applyingId == null) onDismiss() },
        title = { Text("Планы из аккаунта") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!status.signedIn) {
                    Text("Войдите, чтобы получить программы для своего профиля.")
                    FitButton("Подключить аккаунт", onOpenSync, modifier = Modifier.fillMaxWidth())
                }
                else {
                    Text("Учётная запись: ${status.username}")
                    Text("План загрузится только после вашего нажатия. Старые программы и результаты сохранятся; цели активности с теми же ключами обновятся.", style = MaterialTheme.typography.bodySmall)
                    FitButton("Обновить планы", { sync.scheduleSoon(immediate = true) }, kind = FitButtonKind.Outlined,
                        enabled = !status.busy && status.enabled && applyingId == null)
                    if (status.busy) Text("Получаем планы и разборы…")
                    status.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!status.enabled || status.wifiOnly) {
                        Text(if (!status.enabled) "Синхронизация выключена. Полученные планы доступны без сети."
                            else "Новые планы загружаются при подключении к безлимитной сети.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onOpenSync, enabled = applyingId == null) { Text("Настройки синхронизации") }
                    }
                    if (deliveries.cards.isEmpty()) Text("Доставленных планов пока нет. Попросите ассистента отправить план в вашу учётную запись и обновите список.")
                    if (deliveries.truncated) Text("Показаны последние сохранённые предложения (до 100, не более 8 МиБ). Для более старого плана попросите повторную доставку.", style = MaterialTheme.typography.bodySmall)
                    deliveries.cards.forEach { item ->
                        val report = item.report
                        val id = report["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val delivery = item.delivery
                        val target = profiles.firstOrNull { it.id == delivery?.athleteId }
                        val session = displaySession
                        val reason = when {
                            delivery == null -> item.error ?: "Не удалось прочитать план"
                            session == null || report["deviceId"]?.jsonPrimitive?.contentOrNull != session.deviceId -> "План предназначен для другого телефона"
                            delivery.diaryId != container.settings.diaryId -> "План предназначен для другого дневника"
                            target == null || target.isArchived -> "Профиль плана отсутствует или скрыт"
                            delivery.athleteId != ownerId -> "Для загрузки выберите профиль «${target.name}»"
                            else -> null
                        }
                        var expanded by remember(id) { mutableStateOf(false) }
                        var failure by remember(id, ownerId) { mutableStateOf<String?>(null) }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(delivery?.plan?.name ?: report["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), style = MaterialTheme.typography.titleSmall)
                                Text(formatReportTime(report["createdAt"]?.jsonPrimitive?.contentOrNull.orEmpty()), style = MaterialTheme.typography.labelSmall)
                                if (delivery != null) {
                                    Text("Профиль: ${target?.name ?: delivery.athleteId}", style = MaterialTheme.typography.bodyMedium)
                                    Text(delivery.plan.templates.joinToString("\n") { it.name }, style = MaterialTheme.typography.bodySmall)
                                    val source = report["sourceSnapshotSha256"]?.jsonPrimitive?.contentOrNull
                                    if (report["isStale"]?.jsonPrimitive?.booleanOrNull == true ||
                                        (status.snapshotSha256 != null && source != status.snapshotSha256)) {
                                        Text("После подготовки плана дневник изменился. Проверьте рекомендации перед загрузкой.", style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (reason == null && delivery.plan.key in imported) Text("План загружен", style = MaterialTheme.typography.labelLarge)
                                    else FitButton(if (applyingId == id) "Загружаем…" else "Загрузить план", {
                                        val captured = sync.store.session()
                                        if (captured == null) failure = "Войдите в учётную запись заново"
                                        else if (applyingId == null) {
                                            applyingId = id; failure = null
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) { importer.apply(report, captured) }
                                                } catch (cancelled: CancellationException) { throw cancelled }
                                                catch (error: Exception) { failure = error.message ?: "Не удалось загрузить план" }
                                                finally { applyingId = null }
                                            }
                                        }
                                    }, enabled = reason == null && applyingId == null, modifier = Modifier.fillMaxWidth())
                                    failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                    FitButton(if (expanded) "Скрыть содержание" else "Посмотреть план", { expanded = !expanded }, kind = FitButtonKind.Plain)
                                    if (expanded) PlanContents(delivery.plan, preview = true)
                                }
                                reason?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = applyingId == null) { Text("Закрыть") } },
    )
}
