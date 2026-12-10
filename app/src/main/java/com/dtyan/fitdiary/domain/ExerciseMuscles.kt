package com.dtyan.fitdiary.domain

import com.dtyan.fitdiary.domain.Muscle.*

/** Regions of the front/back diagram. Some regions also project the names of deeper muscles. */
enum class Muscle(val label: String) {
    FRONT_DELT("Передняя дельта"),
    SIDE_DELT("Средняя дельта"),
    REAR_DELT("Задняя дельта"),
    PECTORALS("Большая грудная"),
    TRICEPS("Трицепс"),
    BICEPS("Бицепс"),
    BRACHIALIS("Плечевая мышца"),
    BRACHIORADIALIS("Плечелучевая мышца"),
    LATS("Широчайшая мышца спины"),
    UPPER_TRAPS("Верх трапециевидной мышцы"),
    MID_BACK("Средняя трапеция и ромбовидные"),
    ROTATOR_CUFF("Подостная и малая круглая"),
    SERRATUS("Передняя зубчатая"),
    SPINAL_ERECTORS("Разгибатели позвоночника"),
    ABS("Прямая мышца живота"),
    OBLIQUES("Косые мышцы живота"),
    HIP_FLEXORS("Сгибатели бедра"),
    GLUTE_MAX("Большая ягодичная"),
    GLUTE_MED_MIN("Средняя и малая ягодичные"),
    ADDUCTORS("Приводящие мышцы бедра"),
    QUADS("Квадрицепс"),
    HAMSTRINGS("Мышцы задней поверхности бедра"),
    GASTROCNEMIUS("Икроножная"),
    SOLEUS("Камбаловидная"),
    TIBIALIS_ANTERIOR("Передняя большеберцовая"),
}

/** Qualitative roles in the guide's demonstrated technique, shared by the figure and its text. */
data class MuscleProfile(val primary: Set<Muscle>, val secondary: Set<Muscle> = emptySet())

object ExerciseMuscles {
    private val chestPress = MuscleProfile(setOf(PECTORALS), setOf(TRICEPS, FRONT_DELT))
    private val overheadPress = MuscleProfile(setOf(FRONT_DELT, SIDE_DELT), setOf(TRICEPS, UPPER_TRAPS, SERRATUS))
    private val lateralRaise = MuscleProfile(setOf(SIDE_DELT), setOf(FRONT_DELT, UPPER_TRAPS))
    private val elbowExtension = MuscleProfile(setOf(TRICEPS))
    private val dip = MuscleProfile(setOf(TRICEPS, PECTORALS), setOf(FRONT_DELT))
    private val tricepsPress = MuscleProfile(setOf(TRICEPS), setOf(PECTORALS, FRONT_DELT))
    private val curl = MuscleProfile(setOf(BICEPS, BRACHIALIS), setOf(BRACHIORADIALIS))
    private val verticalPull = MuscleProfile(setOf(LATS), setOf(BICEPS, BRACHIALIS, MID_BACK))
    private val row = MuscleProfile(setOf(LATS, MID_BACK), setOf(REAR_DELT, BICEPS, BRACHIALIS))
    private val kneeCurl = MuscleProfile(setOf(HAMSTRINGS), setOf(GASTROCNEMIUS))
    private val calfRaise = MuscleProfile(setOf(GASTROCNEMIUS, SOLEUS))
    private val pushup = MuscleProfile(setOf(PECTORALS), setOf(TRICEPS, FRONT_DELT, SERRATUS))

    private val byGuideKey = mapOf(
        "barbell_bench_press" to chestPress,
        "dumbbell_bench_press" to chestPress,
        "machine_chest_press" to chestPress,
        "pec_fly" to MuscleProfile(setOf(PECTORALS), setOf(FRONT_DELT)),
        "dips" to dip,
        "dip_assisted" to dip,
        "bench_dip_reverse" to tricepsPress,
        "seated_dip_press" to tricepsPress,
        "pullup" to verticalPull,
        "pullup_assisted" to verticalPull,
        "lat_pulldown" to verticalPull,
        "seated_cable_row" to row,
        "chest_supported_row" to row,
        "bent_over_row" to row.copy(secondary = row.secondary + SPINAL_ERECTORS),
        // The guide teaches hip extension on the bench with a neutral spine.
        "back_extension" to MuscleProfile(setOf(GLUTE_MAX, HAMSTRINGS), setOf(SPINAL_ERECTORS)),
        "barbell_squat" to MuscleProfile(setOf(QUADS, GLUTE_MAX), setOf(ADDUCTORS, SPINAL_ERECTORS)),
        "hack_squat" to MuscleProfile(setOf(QUADS), setOf(GLUTE_MAX)),
        "leg_press" to MuscleProfile(setOf(QUADS, GLUTE_MAX), setOf(ADDUCTORS)),
        "leg_extension" to MuscleProfile(setOf(QUADS)),
        "seated_leg_curl" to kneeCurl,
        "lying_leg_curl" to kneeCurl,
        "machine_calf_raise" to calfRaise,
        "supported_calf_raise" to calfRaise,
        "seated_hip_abduction" to MuscleProfile(setOf(GLUTE_MED_MIN), setOf(GLUTE_MAX)),
        "bench_sit_to_stand" to MuscleProfile(setOf(QUADS, GLUTE_MAX)),
        "glute_bridge" to MuscleProfile(setOf(GLUTE_MAX), setOf(HAMSTRINGS)),
        "seated_dumbbell_press" to overheadPress,
        "standing_barbell_press" to overheadPress,
        "lateral_raise" to lateralRaise,
        "machine_lateral_raise" to lateralRaise,
        "reverse_pec_fly" to MuscleProfile(setOf(REAR_DELT), setOf(MID_BACK)),
        "face_pull" to MuscleProfile(setOf(REAR_DELT, MID_BACK), setOf(ROTATOR_CUFF, BICEPS)),
        "barbell_curl" to curl,
        "dumbbell_curl" to curl,
        "machine_biceps_curl" to curl,
        "hammer_curl" to MuscleProfile(setOf(BRACHIALIS, BRACHIORADIALIS), setOf(BICEPS)),
        "lying_triceps_extension" to elbowExtension,
        "triceps_pushdown" to elbowExtension,
        "machine_triceps_extension" to elbowExtension,
        "crunch" to MuscleProfile(setOf(ABS), setOf(OBLIQUES)),
        "hanging_leg_raise" to MuscleProfile(setOf(HIP_FLEXORS), setOf(ABS, OBLIQUES)),
        "dead_bug" to MuscleProfile(setOf(ABS, OBLIQUES), setOf(HIP_FLEXORS)),
        "plank" to MuscleProfile(setOf(ABS, OBLIQUES), setOf(SERRATUS, GLUTE_MAX, QUADS)),
        "pushup_standard" to pushup,
        "pushup_wide" to pushup,
        "pushup_narrow" to MuscleProfile(setOf(TRICEPS, PECTORALS), setOf(FRONT_DELT, SERRATUS)),
        "pushup_knees" to pushup,
        "pushup_incline" to pushup,
        "pushup_low" to pushup,
        "pushup_high" to pushup,
        "walking" to MuscleProfile(
            setOf(QUADS, GLUTE_MAX, GLUTE_MED_MIN, HAMSTRINGS, GASTROCNEMIUS, SOLEUS),
            setOf(TIBIALIS_ANTERIOR, HIP_FLEXORS),
        ),
    )

    fun forGuide(guide: ExerciseGuide): MuscleProfile? =
        if (guide.isGeneric) null else byGuideKey[guide.key]
}
