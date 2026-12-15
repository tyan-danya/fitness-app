package com.dtyan.fitdiary.ui.nutrition

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dtyan.fitdiary.data.db.Meal
import com.dtyan.fitdiary.data.MealMediaStore
import com.dtyan.fitdiary.domain.MealType
import com.dtyan.fitdiary.ui.common.FitButton
import com.dtyan.fitdiary.ui.common.FitButtonKind
import com.dtyan.fitdiary.ui.common.Format
import com.dtyan.fitdiary.ui.common.icon
import com.dtyan.fitdiary.ui.common.pressScale
import com.dtyan.fitdiary.ui.theme.fitAccents

/** Колбэки формы приёма пищи — собраны в один объект, чтобы сигнатура шторки не расползалась. */
data class MealEditorActions(
    val onNameChange: (String) -> Unit,
    val onMealTypeChange: (MealType) -> Unit,
    val onServingChange: (String) -> Unit,
    val onBasisChange: (EntryBasis) -> Unit,
    val onCaloriesChange: (String) -> Unit,
    val onProteinChange: (String) -> Unit,
    val onFatChange: (String) -> Unit,
    val onCarbsChange: (String) -> Unit,
    val onEstimateLaterChange: (Boolean) -> Unit,
    val onEstimateAi: () -> Unit,
    val onOpenAiSettings: () -> Unit,
    val onApplyRecent: (Meal) -> Unit,
    val onSave: () -> Unit,
    val onDismiss: () -> Unit,
    val onRecord: () -> Unit = {},
    val onStopRecording: () -> Unit = {},
    val onPhotoCamera: () -> Unit = {},
    val onPhotoGallery: () -> Unit = {},
    val onRemovePhoto: () -> Unit = {},
    val onRemoveAudio: () -> Unit = {},
    val onToggleManual: () -> Unit = {},
    val onTranscribe: () -> Unit = {},
    val onTranscribeOnline: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onCancelTranscription: () -> Unit = {},
    val onAppendTranscript: () -> Unit = {},
)

/**
 * Нижняя шторка добавления/редактирования приёма пищи — одна форма на оба режима.
 * Quick capture first; optional manual nutrition fields stay in the scrollable body.
 * Save and its error remain visible below the body, including with the keyboard open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealEditorSheet(
    state: MealEditorState,
    recent: List<Meal>,
    aiConfigured: Boolean,
    actions: MealEditorActions,
    mediaStore: MealMediaStore? = null,
    offlineSpeechAvailable: Boolean = true,
    onlineSpeechAvailable: Boolean = true,
) {
    val canDismiss by rememberUpdatedState(!state.mediaBusy && !state.saving)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss })
    var discard by rememberSaveable(state.draftId) { mutableStateOf(false) }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Удалить черновик?") },
        text = { Text("Введённые изменения и новые вложения будут удалены.") },
        confirmButton = { TextButton(onClick = { discard = false; actions.onDiscard() }) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Оставить") } },
    )
    val per100 = state.basis == EntryBasis.PER_100G

    ModalBottomSheet(
        onDismissRequest = { if (!state.saving) actions.onDismiss() },
        sheetState = sheetState,
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
        Column(
            modifier = Modifier.weight(1f, fill = false)
                .fillMaxWidth()
                .testTag("meal-editor-fields")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (state.isNew) "Записать еду" else "Редактировать приём",
                style = MaterialTheme.typography.titleLarge,
            )

            // Тип приёма: предвыбран по времени, меняется одним тапом
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MealType.ORDERED.forEach { type ->
                    FilterChip(
                        enabled = !state.saving,
                        selected = state.mealType == type,
                        onClick = { actions.onMealTypeChange(type) },
                        label = { Text(type.title) },
                        leadingIcon = { Icon(type.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = fitAccents.nutritionContainer,
                            selectedLabelColor = fitAccents.onNutritionContainer,
                        ),
                    )
                }
            }

            if (state.isNew && recent.isNotEmpty() && state.manualExpanded) {
                MiniSectionLabel(text = "Недавнее")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recent, key = { it.id }) { meal ->
                        RecentMealChip(meal = meal, onClick = { actions.onApplyRecent(meal) })
                    }
                }
            }

            MealVoiceCapture(state, mediaStore, actions, offlineSpeechAvailable, onlineSpeechAvailable)
            OutlinedTextField(
                value = state.name,
                onValueChange = actions.onNameChange,
                modifier = Modifier.fillMaxWidth().testTag("meal-description"),
                label = { Text("Что съели?") },
                placeholder = { Text("Например: тарелка супа, хлеб и чай") },
                minLines = 2, maxLines = 5,
                enabled = !state.saving,
            )

            MealPhotoCapture(state, mediaStore, actions)
            Text("Можно сохранить описание, фото или голос. Вес и КБЖУ необязательны.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FitButton(if (state.manualExpanded) "Скрыть вес и КБЖУ" else "Указать вес и КБЖУ вручную",
                actions.onToggleManual, Modifier.fillMaxWidth(), kind = FitButtonKind.Plain, enabled = !state.saving)

            if (state.name.isNotBlank() || state.audioPath != null || state.photoPath != null || state.manualExpanded) {
                FitButton("Удалить черновик", { discard = true }, Modifier.fillMaxWidth(),
                    kind = FitButtonKind.Plain, enabled = !state.saving && !state.mediaBusy && !state.recording)
            }
            if (state.manualExpanded) {

            OutlinedTextField(
                value = state.servingText,
                enabled = !state.saving,
                onValueChange = actions.onServingChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Вес порции, г") },
                singleLine = true,
                isError = per100 && state.servingText.isNotBlank() && !state.servingValid,
                supportingText = if (per100 && state.servingText.isBlank() && !state.estimateLater) {
                    { Text("Нужен, чтобы посчитать итог из значений на 100 г") }
                } else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
            )

            // Режим ввода: как на упаковке (на 100 г) или сразу итог порции
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    enabled = !state.saving,
                    selected = per100,
                    onClick = { actions.onBasisChange(EntryBasis.PER_100G) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    label = { Text("На 100 г") },
                )
                SegmentedButton(
                    enabled = !state.saving,
                    selected = !per100,
                    onClick = { actions.onBasisChange(EntryBasis.TOTAL) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    label = { Text("Вся порция") },
                )
            }

            // Калории — главное число формы, поэтому вводится крупно
            OutlinedTextField(
                value = state.caloriesText,
                enabled = !state.saving,
                onValueChange = actions.onCaloriesChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.headlineSmall,
                label = { Text(if (per100) "Ккал на 100 г" else "Калории, всего") },
                singleLine = true,
                isError = state.caloriesText.isNotBlank() && !state.caloriesValid,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
            )
            val suffix = if (per100) " на 100 г" else ""
            MacroField(state.proteinText, actions.onProteinChange, "Белки, г$suffix", ImeAction.Next, !state.saving)
            MacroField(state.fatText, actions.onFatChange, "Жиры, г$suffix", ImeAction.Next, !state.saving)
            MacroField(state.carbsText, actions.onCarbsChange, "Углеводы, г$suffix", ImeAction.Done, !state.saving)

            // Живой итог порции — то, что попадёт в дневник
            val totals = state.totals
            if (per100 && totals != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = fitAccents.nutritionContainer,
                    contentColor = fitAccents.onNutritionContainer,
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            text = "Итого порция ${Format.weight(state.servingG ?: 0.0)} г",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = "${totals.calories} ккал · Б ${Format.weight(totals.proteinG)} · " +
                                "Ж ${Format.weight(totals.fatG)} · У ${Format.weight(totals.carbsG)}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }

            // Расчёт через ИИ: кнопка + статус; без ключа ведёт в настройки
            if (aiConfigured) FitButton(
                text = when {
                    state.estimating -> "Считаем…"
                    aiConfigured -> "Рассчитать через ИИ"
                    else -> "Настроить расчёт через ИИ"
                },
                onClick = { if (aiConfigured) actions.onEstimateAi() else actions.onOpenAiSettings() },
                modifier = Modifier.fillMaxWidth(),
                kind = FitButtonKind.Outlined,
                icon = Icons.Rounded.AutoAwesome,
                loading = state.estimating,
                enabled = state.canEstimate,
            )
            state.estimateError?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            state.estimateNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // «Рассчитать позже»: сохранить заметку до получения расчёта.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.saving) { actions.onEstimateLaterChange(!state.estimateLater) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.estimateLater, onCheckedChange = actions.onEstimateLaterChange, enabled = !state.saving)
                Column {
                    Text("Рассчитать позже", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Синхронизация заполнит КБЖУ после разбора. До этого запись не входит в итог.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            FitButton(
                text = if (state.saving) "Сохраняем…" else "Сохранить",
                onClick = actions.onSave,
                modifier = Modifier.fillMaxWidth().testTag("meal-editor-save").pressScale(),
                enabled = state.canSave,
                loading = state.saving,
            )
        }
        }
    }
}

/** Мини-заголовок секции внутри шторки: иконка в плашке цвета раздела + подпись. */
@Composable
private fun MiniSectionLabel(text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = fitAccents.nutritionContainer,
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = fitAccents.nutrition,
                modifier = Modifier
                    .padding(3.dp)
                    .size(14.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Чип недавнего блюда: название и ккал (на 100 г, если так вводилось), тап заполняет форму. */
@Composable
private fun RecentMealChip(meal: Meal, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .widthIn(max = 200.dp)
            .pressScale(),
        shape = CircleShape,
        color = fitAccents.nutritionContainer,
        contentColor = fitAccents.onNutritionContainer,
    ) {
        Column(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = meal.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val p = meal.per100
            Text(
                text = if (meal.needsEstimate) "КБЖУ не рассчитаны" else if (p != null) "${Format.weight(p.kcal)} ккал / 100 г" else "${meal.calories} ккал",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Поле одного макронутриента: Double, необязательное (пусто = 0), десятичная клавиатура. */
@Composable
private fun MacroField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    imeAction: ImeAction,
    enabled: Boolean,
) {
    OutlinedTextField(
        value = value,
        enabled = enabled,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Decimal,
            imeAction = imeAction,
        ),
    )
}
