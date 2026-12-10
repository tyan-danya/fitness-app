package com.dtyan.fitdiary.ui.sync

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dtyan.fitdiary.appContainer
import com.dtyan.fitdiary.data.repo.DailyStrengthDelivery
import com.dtyan.fitdiary.data.sync.DiarySync
import com.dtyan.fitdiary.data.sync.PlanRead
import com.dtyan.fitdiary.data.sync.SyncLink
import com.dtyan.fitdiary.data.sync.SyncStatus
import java.text.DateFormat
import java.util.Date

internal enum class InboxStage { SIGNED_OUT, PAUSED, OFFLINE, WAIT_WIFI, QUEUED, CHECKING, ERROR, AVAILABLE }

internal fun inboxStage(status: SyncStatus, link: SyncLink): InboxStage = when {
    !status.signedIn -> InboxStage.SIGNED_OUT
    !status.enabled -> InboxStage.PAUSED
    link == SyncLink.OFFLINE -> InboxStage.OFFLINE
    !link.allows(status.wifiOnly) -> InboxStage.WAIT_WIFI
    status.planRead == PlanRead.CHECKING -> InboxStage.CHECKING
    status.planRead == PlanRead.QUEUED -> InboxStage.QUEUED
    status.planError != null -> InboxStage.ERROR
    else -> InboxStage.AVAILABLE
}

private val InboxStage.inProgress get() = this == InboxStage.QUEUED || this == InboxStage.CHECKING
private val InboxStage.limited get() = this == InboxStage.WAIT_WIFI || this == InboxStage.OFFLINE || this == InboxStage.ERROR
internal fun InboxStage.label(newCount: Int): String = when (this) {
    InboxStage.SIGNED_OUT -> "Подключить планы из аккаунта"
    InboxStage.PAUSED -> "Автопроверка планов выключена"
    InboxStage.OFFLINE -> "Нет интернета"
    InboxStage.WAIT_WIFI -> "Ждём Wi-Fi или безлимитную сеть"
    InboxStage.QUEUED -> "Готовим проверку планов…"
    InboxStage.CHECKING -> "Ищем новые планы…"
    InboxStage.ERROR -> "Не удалось проверить планы"
    InboxStage.AVAILABLE -> if (newCount > 0) "Новые планы · $newCount" else "Планы из аккаунта"
}

private fun InboxStage.description(status: SyncStatus): String = when (this) {
    InboxStage.SIGNED_OUT -> "Войдите для получения программ."
    InboxStage.PAUSED -> "Полученные программы доступны на этом телефоне."
    InboxStage.OFFLINE, InboxStage.WAIT_WIFI -> "Проверим автоматически при подключении. Сохранённые программы доступны."
    InboxStage.QUEUED, InboxStage.CHECKING -> "Получаем программы из вашей учётной записи."
    InboxStage.ERROR -> status.planError.orEmpty()
    InboxStage.AVAILABLE -> if (status.lastPlansAt > 0)
        "Последняя проверка: " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(status.lastPlansAt))
        else "Автоматическая проверка включена."
}

/** Shared native entry on Today and Programs. Tapping an offline/error banner still opens the cached inbox. */
@Composable
fun AccountPlansBanner(modifier: Modifier = Modifier, hideWhenSignedOut: Boolean = false) {
    val container = LocalContext.current.appContainer
    val sync = container.diarySync
    val status by sync.store.status.collectAsStateWithLifecycle()
    if (hideWhenSignedOut && !status.signedIn) return
    val link by sync.network.collectAsStateWithLifecycle()
    val owner by container.profiles.activeId.collectAsStateWithLifecycle()
    val stored by remember(owner, container) { container.database.activityDao().observePlans(owner) }
        .collectAsStateWithLifecycle(emptyList())
    val deliveries by rememberAccountPlanCards(sync)
    val newCount = remember(deliveries, owner, stored) {
        val saved = stored.mapTo(hashSetOf()) { it.planKey }
        deliveries.cards.mapNotNull { it.delivery }
            .filter { it.athleteId == owner && it.diaryId == container.settings.diaryId && it.plan.key !in saved && !DailyStrengthDelivery.isDaily(it.plan) }
            .distinctBy { it.plan.key }.size
    }
    val stage = inboxStage(status, link)
    var inbox by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    Surface(
        onClick = { if (status.signedIn) inbox = true else settings = true },
        modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = if (stage.limited) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (stage.limited) Icons.Rounded.CloudOff else if (newCount > 0) Icons.Rounded.MoveToInbox
                    else Icons.Rounded.CloudDownload, null, Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(stage.label(newCount), style = MaterialTheme.typography.labelLarge)
                    if (stage.limited || (newCount > 0 && stage != InboxStage.AVAILABLE)) {
                        Text(if (newCount > 0) "Доступны новые планы · $newCount" else stage.description(status),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
            }
            if (stage.inProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (settings) DiarySyncDialog(sync, onDismiss = { settings = false })
    else if (inbox) AccountPlansDialog(sync, onOpenSync = { settings = true }, onDismiss = { inbox = false })
}

@Composable
internal fun PlanCheckStatus(sync: DiarySync, status: SyncStatus, onOpenSync: (() -> Unit)? = null) {
    val link by sync.network.collectAsStateWithLifecycle()
    val stage = inboxStage(status, link)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stage.label(0), style = MaterialTheme.typography.titleSmall)
                Text(stage.description(status), style = MaterialTheme.typography.bodySmall)
            }
            if (stage.inProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (stage == InboxStage.AVAILABLE || stage == InboxStage.ERROR) {
                TextButton(onClick = { sync.checkPlans(force = true) }) {
                    Text(if (stage == InboxStage.ERROR) "Повторить проверку" else "Проверить сейчас")
                }
            } else if (onOpenSync != null && (stage == InboxStage.PAUSED || stage == InboxStage.WAIT_WIFI || stage == InboxStage.OFFLINE)) {
                TextButton(onClick = onOpenSync) { Text("Настройки синхронизации") }
            }
        }
    }
}
