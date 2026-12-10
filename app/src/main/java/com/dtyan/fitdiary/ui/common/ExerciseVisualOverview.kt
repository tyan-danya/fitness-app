package com.dtyan.fitdiary.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.domain.ExerciseGuide
import com.dtyan.fitdiary.domain.ExerciseMuscles
import com.dtyan.fitdiary.domain.Muscle
import com.dtyan.fitdiary.domain.MuscleProfile

@Composable
internal fun ExerciseVisualOverview(
    guide: ExerciseGuide, displayName: String, photoPath: String?, onOpenPhoto: () -> Unit,
) {
    val profile = ExerciseMuscles.forGuide(guide)
    val art = ExerciseArtwork.find(guide.key)
    var showGuide by rememberSaveable(guide.key, displayName) { mutableStateOf(false) }
    var showMuscles by rememberSaveable(guide.key, displayName) { mutableStateOf(false) }
    if (displayName.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val previewHeight = (maxWidth * 0.47f).coerceAtMost(156.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(modifier = Modifier.weight(1f).height(previewHeight),
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ExercisePhotoThumb(photoPath, previewHeight, Modifier.fillMaxSize()
                            .clickable(role = Role.Button,
                                onClickLabel = if (photoPath == null) "Открыть схему движения" else "Открыть фото тренажёра") {
                                if (photoPath == null) showGuide = true else onOpenPhoto()
                            }) {
                            Box(Modifier.fillMaxSize().semantics { contentDescription = "Схема движения: $displayName" }
                                .then(if (photoPath != null) Modifier.clickable(role = Role.Button) { showGuide = true } else Modifier)) {
                                GuidePicture(art, previewHeight)
                            }
                        }
                    }
                }
                if (profile != null) {
                    Surface(modifier = Modifier.weight(1f).height(previewHeight),
                        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Box(Modifier.fillMaxSize().testTag("exercise-muscle-preview").clickable(role = Role.Button, onClickLabel = "Увеличить карту мышц") {
                            showMuscles = true
                        }.padding(horizontal = 3.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                            MuscleDiagram(profile.primary, profile.secondary, Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        if (profile != null) MuscleLegend(profile)
    }
    if (showGuide || showMuscles) ExerciseGuideDialog(guide, photoPath, displayName, musclesFirst = showMuscles) {
        showMuscles = false
        showGuide = false
    }
}

@Composable
internal fun MuscleGuideSection(profile: MuscleProfile) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Работающие мышцы", style = MaterialTheme.typography.titleMedium)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                MuscleDiagram(profile.primary, profile.secondary,
                    Modifier.widthIn(max = 400.dp).fillMaxWidth().heightIn(max = 360.dp))
            }
        }
        MuscleLegend(profile)
    }
}

@Composable
private fun MuscleLegend(profile: MuscleProfile) {
    val colors = muscleDiagramColors()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        MuscleLegendLine("Основные", profile.primary, colors.primary, primary = true)
        if (profile.secondary.isNotEmpty()) MuscleLegendLine("Помогают", profile.secondary, colors.secondary, primary = false)
    }
}

@Composable
private fun MuscleLegendLine(title: String, muscles: Set<Muscle>, color: Color, primary: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(top = 5.dp).size(9.dp)
            .background(color, if (primary) CircleShape else RoundedCornerShape(2.dp)))
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(title) }
            append(" · ")
            append(muscles.joinToString(", ") { it.label.replaceFirstChar(Char::lowercase) })
        }, style = MaterialTheme.typography.bodySmall)
    }
}
