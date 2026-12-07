package com.dtyan.fitdiary.ui.sync

import com.dtyan.fitdiary.data.sync.PlanRead
import com.dtyan.fitdiary.data.sync.SyncLink
import com.dtyan.fitdiary.data.sync.SyncStatus
import com.dtyan.fitdiary.data.sync.readableSyncMessage
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InboxStageTest {
    private val active = SyncStatus(signedIn = true, enabled = true, wifiOnly = true)

    @Test fun waitingForAnAllowedConnectionIsDistinctFromFetching() {
        val queued = active.copy(planRead = PlanRead.QUEUED)
        assertThat(inboxStage(queued, SyncLink.OFFLINE)).isEqualTo(InboxStage.OFFLINE)
        assertThat(inboxStage(queued, SyncLink.METERED)).isEqualTo(InboxStage.WAIT_WIFI)
        assertThat(inboxStage(queued, SyncLink.UNMETERED)).isEqualTo(InboxStage.QUEUED)
        assertThat(inboxStage(queued.copy(wifiOnly = false), SyncLink.METERED)).isEqualTo(InboxStage.QUEUED)
        assertThat(inboxStage(active.copy(planRead = PlanRead.CHECKING), SyncLink.UNMETERED)).isEqualTo(InboxStage.CHECKING)
    }

    @Test fun disabledAndSignedOutDoNotShowRetryOrStaleProgress() {
        val previous = active.copy(planError = "Сбой", planRead = PlanRead.CHECKING)
        assertThat(inboxStage(previous.copy(enabled = false), SyncLink.OFFLINE)).isEqualTo(InboxStage.PAUSED)
        assertThat(inboxStage(previous.copy(signedIn = false), SyncLink.UNMETERED)).isEqualTo(InboxStage.SIGNED_OUT)
        assertThat(inboxStage(active.copy(planError = "Сбой"), SyncLink.UNMETERED)).isEqualTo(InboxStage.ERROR)
        assertThat(inboxStage(active, SyncLink.UNMETERED)).isEqualTo(InboxStage.AVAILABLE)
        assertThat(readableSyncMessage("Unable to resolve host example.invalid")).doesNotContain("example.invalid")
    }
}
