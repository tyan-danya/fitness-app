package com.dtyan.fitdiary.ui.measure

import com.dtyan.fitdiary.data.db.BodyMeasurement
import com.dtyan.fitdiary.domain.MeasurementType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MeasurementDeleteGuardTest {
    @Test fun pendingConfirmationCannotDeleteAfterProfileHistoryOrRecordChanged() {
        val type = MeasurementType.entries.first()
        val item = BodyMeasurement(id = 7, epochDay = 20000, timestamp = 1234, type = type, valueCm = 90.0, athleteId = 1)
        val state = MeasurementsUiState(metrics = listOf(MetricUiState(type, item, null, null, emptyList(), listOf(item))))
        assertThat(canDeleteMeasurement(item, 1, type, state)).isTrue()
        assertThat(canDeleteMeasurement(item, 2, type, state)).isFalse()
        assertThat(canDeleteMeasurement(item, 1, null, state)).isFalse()
        assertThat(canDeleteMeasurement(item, 1, MeasurementType.entries.last(), state)).isFalse()
        assertThat(canDeleteMeasurement(item, 1, type, state.copy(metrics = emptyList()))).isFalse()
        assertThat(canDeleteMeasurement(item.copy(valueCm = 91.0), 1, type, state)).isFalse()
    }
}
