package com.dtyan.fitdiary.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Фирменные акценты разделов и вспомогательные цвета,
 * которых нет в стандартной схеме Material3.
 * Раздел «Тренировки» — зелёный, «Питание» — оранжевый, «Замеры» — бирюзовый, «Статистика» — фиолетовый.
 */
data class FitAccents(
    val workout: Color,
    val workoutContainer: Color,
    val onWorkoutContainer: Color,
    val workoutGradient: List<Color>,
    val nutrition: Color,
    val nutritionContainer: Color,
    val onNutritionContainer: Color,
    val nutritionGradient: List<Color>,
    val stats: Color,
    val statsContainer: Color,
    val onStatsContainer: Color,
    val statsGradient: List<Color>,
    val measure: Color,
    val measureContainer: Color,
    val onMeasureContainer: Color,
    /** Цвета макронутриентов: белки/жиры/углеводы. */
    val protein: Color,
    val fat: Color,
    val carbs: Color,
    /** Золото личных рекордов. */
    val gold: Color,
    /** Текст и иконки на залитых акцентом кнопках раздела. */
    val onWorkout: Color,
    val onNutrition: Color,
    val onMeasure: Color,
    val onStats: Color,
)

val LightFitAccents = FitAccents(
    workout = Color(0xFF17553E),
    workoutContainer = Color(0xFFE7EFDD),
    onWorkoutContainer = Color(0xFF183B2D),
    workoutGradient = listOf(Color(0xFF17553E), Color(0xFF173B30)),
    nutrition = Color(0xFF315C48),
    nutritionContainer = Color(0xFFE7EFDD),
    onNutritionContainer = Color(0xFF183B2D),
    nutritionGradient = listOf(Color(0xFF315C48), Color(0xFF275039)),
    stats = Color(0xFF356047),
    statsContainer = Color(0xFFE7EFDD),
    onStatsContainer = Color(0xFF183B2D),
    statsGradient = listOf(Color(0xFF29543F), Color(0xFF173B30)),
    measure = Color(0xFF17553E),
    measureContainer = Color(0xFFE7EFDD),
    onMeasureContainer = Color(0xFF183B2D),
    protein = Color(0xFF0EA5E9),
    fat = Color(0xFFF59E0B),
    carbs = Color(0xFFA855F7),
    gold = Color(0xFFD97706),
    onWorkout = Color(0xFFFFFFFF),
    onNutrition = Color(0xFFFFFFFF),
    onMeasure = Color(0xFFFFFFFF),
    onStats = Color(0xFFFFFFFF),
)

val DarkFitAccents = FitAccents(
    workout = Color(0xFFA6E7BD),
    workoutContainer = Color(0xFF263B30),
    onWorkoutContainer = Color(0xFFD9EDDF),
    workoutGradient = listOf(Color(0xFF17553E), Color(0xFF173B30)),
    nutrition = Color(0xFFACCBB0),
    nutritionContainer = Color(0xFF263B30),
    onNutritionContainer = Color(0xFFD9EDDF),
    nutritionGradient = listOf(Color(0xFF315C48), Color(0xFF275039)),
    stats = Color(0xFFA6E7BD),
    statsContainer = Color(0xFF263B30),
    onStatsContainer = Color(0xFFD9EDDF),
    statsGradient = listOf(Color(0xFF29543F), Color(0xFF173B30)),
    measure = Color(0xFFA6E7BD),
    measureContainer = Color(0xFF263B30),
    onMeasureContainer = Color(0xFFD9EDDF),
    protein = Color(0xFF38BDF8),
    fat = Color(0xFFACCBB0),
    carbs = Color(0xFFC084FC),
    gold = Color(0xFFFACC15),
    onWorkout = Color(0xFF183B2D),
    onNutrition = Color(0xFF183B2D),
    onMeasure = Color(0xFF183B2D),
    onStats = Color(0xFF183B2D),
)

val LocalFitAccents = staticCompositionLocalOf { LightFitAccents }

/** Доступ к акцентам из composable: `fitAccents.workout`. */
val fitAccents: FitAccents
    @Composable
    @ReadOnlyComposable
    get() = LocalFitAccents.current
