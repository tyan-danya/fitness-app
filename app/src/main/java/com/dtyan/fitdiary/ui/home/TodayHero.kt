package com.dtyan.fitdiary.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.R
import com.dtyan.fitdiary.ui.common.Format
import java.time.LocalDate

@Composable
internal fun WeekSelector(today: LocalDate, selected: Int, plans: Map<Int, TodayPlan>, onDay: (Int) -> Unit) {
    val labels = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
    val monday = today.minusDays(today.dayOfWeek.value - 1L)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        labels.forEachIndexed { index, label ->
            val day = index + 1
            val date = monday.plusDays(index.toLong())
            val planned = plans[day]?.template != null
            val active = day == selected
            val ink = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                .selectable(active, role = Role.Tab, onClick = { onDay(day) })
                .semantics { contentDescription = Format.dateWithDayOfWeek(date) + if (planned) ", есть программа" else "" }
                .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, color = ink, style = MaterialTheme.typography.labelSmall)
                Text(date.dayOfMonth.toString(), color = ink, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.size(4.dp).background(if (planned) ink else Color.Transparent, CircleShape))
            }
        }
    }
}

@Composable
internal fun TodayHero(title: String, eyebrow: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    val green = Color(0xFF173B30)
    val lime = Color(0xFFD4F779)
    Column(Modifier.fillMaxWidth().background(green, MaterialTheme.shapes.large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(eyebrow.uppercase(), color = lime, style = MaterialTheme.typography.labelMedium)
                Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
            Image(painterResource(R.drawable.exercise_barbell_bench_press_1), contentDescription = null, modifier = Modifier.size(76.dp))
        }
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = lime, contentColor = green),
            shape = MaterialTheme.shapes.small) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(action, style = MaterialTheme.typography.labelLarge)
        }
    }
}
