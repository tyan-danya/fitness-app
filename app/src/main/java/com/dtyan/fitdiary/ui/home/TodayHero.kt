package com.dtyan.fitdiary.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.data.db.Exercise
import com.dtyan.fitdiary.domain.ExerciseGuides
import com.dtyan.fitdiary.ui.common.ExerciseGuideThumb

@Composable
internal fun TodayHero(
    title: String,
    eyebrow: String,
    detail: String?,
    exercise: Exercise?,
    action: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val green = Color(0xFF173B30)
    val lime = Color(0xFFD4F779)
    Column(Modifier.fillMaxWidth().background(green, MaterialTheme.shapes.large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(eyebrow, color = lime, style = MaterialTheme.typography.labelLarge)
        Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall)
        if (detail != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (exercise != null) ExerciseGuideThumb(ExerciseGuides.forExercise(exercise), exercise.photoPath,
                size = 56.dp, displayName = exercise.name)
            Text(detail, color = Color.White, style = MaterialTheme.typography.bodyMedium)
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
