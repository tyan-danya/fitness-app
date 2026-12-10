package com.dtyan.fitdiary.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dtyan.fitdiary.domain.Muscle

@Immutable
data class MuscleDiagramColors(val primary: Color, val secondary: Color)

@Composable
fun muscleDiagramColors(): MuscleDiagramColors =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.4f) darkPlate.highlights else lightPlate.highlights

/** Two views of the same diagram, in anatomical position. Deep muscles are surface projections. */
@Composable
fun MuscleDiagram(primary: Set<Muscle>, secondary: Set<Muscle>, modifier: Modifier = Modifier) {
    val palette = if (MaterialTheme.colorScheme.surface.luminance() < 0.4f) darkPlate else lightPlate
    val description = buildString {
        append("Мышцы спереди и сзади. ")
        if (primary.isNotEmpty()) append("Основные: ${primary.joinToString { it.label }}. ")
        if (secondary.isNotEmpty()) append("Дополнительно: ${secondary.joinToString { it.label }}.")
    }
    BoxWithConstraints(
        modifier.clearAndSetSemantics { role = Role.Image; contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val labelSize = minOf(12f, with(density) { (maxWidth / 9.0f).toSp().value }).sp
        val lineHeight = labelSize * 1.25f
        val labelSpace = with(density) { lineHeight.toDp() } + 4.dp
        val naturalHeight = (maxWidth * 1.14f).coerceAtMost(320.dp)
        val illustrationHeight = if (constraints.hasBoundedHeight) {
            minOf(naturalHeight, (maxHeight - labelSpace).coerceAtLeast(0.dp))
        } else naturalHeight
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(illustrationHeight)) {
                val figureScale = minOf(size.height / 289f, (size.width / 2f) / 120f)
                if (figureScale <= 0f) return@Canvas
                listOf(front, back).forEachIndexed { i, plate ->
                    withTransform({
                        translate(
                            left = size.width * (if (i == 0) .25f else .75f),
                            top = (size.height - figureScale * 289f) / 2f,
                        )
                        scale(figureScale, figureScale, pivot = Offset.Zero)
                    }) { drawFigure(plate, primary, secondary, palette) }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("Спереди", "Сзади").forEach { side ->
                    Text(side, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = labelSize, lineHeight = lineHeight),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

private data class PlateColors(
    val highlights: MuscleDiagramColors,
    val skin: Color, val neutral: Color, val line: Color, val seam: Color, val hatch: Color,
)
private val lightPlate = PlateColors(
    MuscleDiagramColors(Color(0xFF176044), Color(0xFFDBA341)),
    Color(0xFFE5EAE6), Color(0xFFCBD5CF), Color(0xFF778982), Color(0xFF99ABA2), Color(0xFF97691E),
)
private val darkPlate = PlateColors(
    MuscleDiagramColors(Color(0xFF74D6A6), Color(0xFFF0BA61)),
    Color(0xFF394640), Color(0xFF4F5D56), Color(0xFF94A59B), Color(0xFF718177), Color(0xFF92682C),
)

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()
private data class Region(val muscle: Muscle, val shape: Path)
private fun region(muscle: Muscle, data: String) = Region(muscle, path(data))
private data class Plate(val regions: List<Region>, val details: List<Path>)

// All paths use millimetre-like drawing units in one hemibody (centre at x=0). Mirroring the
// paths gives both limbs identical attachment points and keeps highlights aligned at every size.
private val silhouette = path(
    "M0 2 C5.8 2 10.2 5.6 10.8 11.3 L11.1 15.7 " +
    "C13 14.5 13.7 16.6 12.8 19.2 L11.4 22.4 Q10.7 24 9.8 23.4 " +
    "Q9.1 26.7 6.7 29.2 L7.4 33.8 Q8.2 36.2 12.4 37.8 L22.8 41 " +
    "Q30.7 41.6 34.9 49.3 Q37.7 53.9 38.4 61.7 " +
    "Q40.2 67.7 42 74.2 Q44.6 82.3 43.9 88.2 Q44.5 93.7 46.3 97.8 " +
    "Q51.6 105.6 52.1 115.4 Q52.6 123.8 53.8 132.4 L54.7 137.2 " +
    "Q57 141.6 57 145.9 L57.8 153.6 Q57.9 156.4 56 155.6 " +
    "L55.1 149.2 L55.6 157.4 Q55.4 159.6 53.8 158.7 L52.2 151.1 " +
    "L52.9 158.8 Q52.9 160.5 51.4 159.8 L49.1 151.9 L50 157.7 " +
    "Q49.8 159 48.5 158.3 Q45.9 151 45.8 145.2 L44.9 148.7 " +
    "Q43.6 151.5 42.2 150.7 Q41.7 150.3 42.3 148.8 L43.4 143.5 " +
    "Q43.5 141 45.2 137.9 L46.6 134.4 Q46.2 130.5 44.5 126.6 " +
    "Q39.6 116.1 38.8 107.6 L38.2 101.4 Q37.8 98.4 35.7 95.3 " +
    "Q31.1 88.2 29.6 81.6 L26.2 70.4 Q25.1 68.4 24.5 71.6 " +
    "Q22.2 82.2 20 88 Q17 98.5 17.6 104.4 Q18.2 109.8 21.5 117.8 " +
    "Q25.1 127.4 25.6 138.1 Q26.1 150.3 23.6 164.1 " +
    "Q21.7 177.2 19.3 191.2 Q18.6 196.4 19.1 199.6 Q20.4 204.7 19.1 209.1 " +
    "Q19.4 215.1 22 222.7 Q24.6 233 21.4 244.3 Q18.7 253 17.1 266.8 " +
    "L16.8 272.3 Q17.6 275.7 20.4 277.8 L24.8 281.7 Q26.1 284 24.2 285.1 " +
    "Q21.5 286.8 15.6 286.1 L9.1 285.8 Q6.5 285.7 6.7 282.6 L7.5 277.8 " +
    "Q8.3 274.2 7.6 270.8 L7.4 266.2 Q7.7 257.1 6.1 248.9 " +
    "Q3.7 237.2 5 227.2 Q5.6 221.6 7 215.1 Q7.8 210.8 6.7 207 " +
    "Q4.9 202.4 5.7 197.1 Q6.4 192.7 5.4 184.6 L3.1 168.5 " +
    "Q1.1 160.2 1.4 152.8 Q1.5 149.2 0 148"
)

private val outlineStroke = Stroke(.95f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val seamStroke = Stroke(.62f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val detailStroke = Stroke(.53f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.drawFigure(
    plate: Plate, primary: Set<Muscle>, secondary: Set<Muscle>, palette: PlateColors,
) {
    for (sign in listOf(1f, -1f)) {
        withTransform({ scale(sign, 1f, pivot = Offset.Zero) }) {
            drawPath(silhouette, palette.skin)
            for ((muscle, shape) in plate.regions) {
                val active = muscle in primary
                val supporting = !active && muscle in secondary
                val fill = when {
                    active -> palette.highlights.primary
                    supporting -> palette.highlights.secondary
                    else -> palette.neutral
                }
                drawPath(shape, fill)
                drawPath(shape, if (active || supporting) palette.skin else palette.seam, style = seamStroke)
                if (supporting) {
                    // Hatching retains the distinction in greyscale. Draw only across this region.
                    val bounds = shape.getBounds()
                    clipPath(shape) {
                        var y = bounds.top - bounds.width
                        while (y < bounds.bottom) {
                            drawLine(palette.hatch, Offset(bounds.left, y + bounds.width),
                                Offset(bounds.right, y), strokeWidth = .58f)
                            y += 4f
                        }
                    }
                }
            }
            for (detail in plate.details) drawPath(detail, palette.seam, style = detailStroke)
            drawPath(silhouette, palette.line, style = outlineStroke)
        }
    }
}

private val front = Plate(
    regions = listOf(
        region(Muscle.UPPER_TRAPS, "M7.2 34.4 Q11.2 38.1 22.4 41.3 L18.4 42.4 Q12.1 41.9 9.1 40.1 Z"),
        region(Muscle.PECTORALS, "M1.2 45.3 Q10.2 41.8 20.5 43.3 Q24.7 43.8 27.7 46.3 L26.2 55.4 L29.4 62 Q25.8 62.6 22.3 66.4 Q15.8 72.5 5.9 71.3 Q1.6 70.8 1.3 66 Z"),
        region(Muscle.FRONT_DELT, "M22.2 42.7 Q29.4 41.4 32.4 46.8 Q34.1 54 34.8 63.3 L33.6 68.2 Q29.9 59.5 26.5 56.8 Q25.4 48.4 22.2 42.7 Z"),
        region(Muscle.SIDE_DELT, "M30.8 44.8 Q37.4 48.7 38.1 60.5 L39.5 66.4 Q37.5 66.5 34.3 69.7 Q35.2 63.5 33.6 55.1 Z"),
        region(Muscle.TRICEPS, "M39.4 67.8 Q42 73.4 43.3 80.5 Q44.4 87.7 43.8 91.8 L42 89.3 Q42 76.8 37.7 69.9 Z"),
        region(Muscle.BICEPS, "M29.5 62.9 Q32.7 65.3 34.4 69.7 Q37.7 68.1 39.5 75.3 Q42.6 86.3 39.7 94.1 L38.4 97.5 Q36.9 91.2 33.6 86.9 Q30.4 81.6 29.7 74.1 Z"),
        region(Muscle.BRACHIALIS, "M40.8 79.9 Q43.9 86.9 43.1 93.2 L41.3 98.3 L39.7 95.3 Q41.8 89.7 40.8 79.9 Z"),
        region(Muscle.BRACHIORADIALIS, "M43.2 91.7 Q48.6 99 50.5 108.2 Q52.1 116 51.8 125.4 L52.8 132.7 Q49.5 121.4 45.9 115.5 Q42.2 108.8 42.4 102.8 Z"),
        region(Muscle.SERRATUS, "M23.5 66.9 L25.4 65.8 Q24.2 73.9 22.6 80.4 L20.9 85.8 L18.3 82.8 L15.7 84.5 L16.4 78.9 L13.6 80.4 L15.8 74.3 L13.5 75.4 L15.5 71.7 Q20.6 70.2 23.5 66.9 Z"),
        region(Muscle.ABS, "M1.1 72.7 Q6.6 74.3 11.8 72.7 L10.9 81.5 Q6.8 83.3 1.2 81.7 Z"),
        region(Muscle.ABS, "M1.1 83.5 Q6.7 85.4 10.8 83.4 L9.8 92.2 Q6.2 94.1 1 92.1 Z"),
        region(Muscle.ABS, "M1 94.1 Q6.3 96 9.7 94.2 L9.3 102.6 Q5.9 104.8 1 103.4 Z"),
        region(Muscle.ABS, "M1 105.3 Q6.2 106.5 9.1 104.5 L8.8 113.5 Q7.8 122.7 1.1 132.3 Z"),
        region(Muscle.OBLIQUES, "M13.7 78.2 L13.2 82.7 L15.2 81.4 L14.9 86.8 L18.2 84.4 L20.7 87.7 Q17.1 98.3 17.3 104.5 Q17.5 107.8 19.5 113 L14.8 116.8 L9.5 121.4 Q10.7 114.7 10.4 106.4 L11.2 89.2 Z"),
        region(Muscle.GLUTE_MED_MIN, "M19.6 114.4 Q23.9 123.3 24.7 132.2 Q22.3 129 19.8 126.3 L16.7 121.2 Z"),
        region(Muscle.HIP_FLEXORS, "M9.6 123.2 L15.2 119.5 Q17.6 124.8 16.7 130.5 Q17 135.3 14.2 141 L9 149.6 Q10.7 138.9 8.6 133.6 L6.8 128.5 Z"),
        region(Muscle.ADDUCTORS, "M5.7 130.5 Q9.9 134.7 8.3 145.1 Q6.7 155.1 8 167.6 L7.8 180.8 Q5.3 174.3 3.8 164.5 Q1.6 155.9 2.4 148.1 Q3.9 139.6 5.7 130.5 Z"),
        region(Muscle.QUADS, "M18 128.5 Q21 130.3 22 139.4 Q23.1 151.4 19.2 168.7 Q16.2 182.2 13.3 192.5 Q12.7 180 10.8 174.8 Q8.6 164 10.7 151.8 Q12.6 139.7 18 128.5 Z"),
        region(Muscle.QUADS, "M22.4 132.1 Q25.9 139.4 24 155.3 Q22.2 175.9 18.8 190.8 L16.2 196.1 L14.8 193.9 Q17.7 180.6 20.5 166.8 Q24.6 147.7 22.4 132.1 Z"),
        region(Muscle.QUADS, "M9.3 170.3 Q9.1 177.2 11.2 182.9 Q13.1 188.6 11.5 194 Q9.6 198.2 6.4 197.3 Q6.1 194.7 6.1 188.5 L6.2 182.5 Z"),
        region(Muscle.TIBIALIS_ANTERIOR, "M16.8 210.9 Q19.3 213.8 19.4 223.1 Q19.4 235 16.4 244.2 Q14.2 251.9 12.2 265.8 Q12.2 248.8 12.8 238.1 Q14 222.8 16.8 210.9 Z"),
        region(Muscle.SOLEUS, "M19.7 219.5 Q23.1 227.4 22.3 236.1 Q21.2 244.3 17.2 251.1 Q18 242.4 19.6 234.8 Q20.8 226.1 19.7 219.5 Z"),
    ),
    details = listOf(
        path("M1.3 15.5 Q4.8 13.6 7.6 15.4 M3.2 17.3 Q5.5 18.1 7.1 16.8 M2.1 23.2 Q1.3 23.7 .4 23.5 M.5 26.2 Q2.2 26.1 3.5 25.8 M.8 30.4 Q4.1 30.5 6.5 27.8"),
        path("M9 24.8 Q8.2 32.8 3 40.6 M1.3 43.2 Q9.7 40.8 18.2 41.5 M1 48.6 L.8 63.8"),
        path("M39.4 99.5 Q42.6 100.2 44.2 98 M39.8 104 Q42.8 115.3 46.7 121.6 Q48.7 126.8 49.7 132.7 M47 135.5 Q51.1 136.9 53.6 135.4"),
        path("M.5 134.2 Q6.7 129.1 13.6 123.9 M.5 143.9 Q3.3 139.8 4.8 135.4 M1.7 147.2 L4.2 141.2"),
        path("M7.9 200.3 Q12.2 197.8 16.5 200.1 Q17.1 204.1 13.3 208.4 Q9.3 207.4 7.9 203.8 M11.7 212.2 Q9.7 231.4 10.7 249.5 M10.5 263.1 L9.9 272.8 M11.6 279.3 L9 283.6 M15.4 279.8 L13.7 284.2"),
    ),
)

private val back = Plate(
    regions = listOf(
        region(Muscle.UPPER_TRAPS, "M1 30.4 Q4.3 32.1 6.6 29.7 Q6.4 35.9 12.7 38.3 L24.1 41.9 Q18.9 42.4 14.4 46.5 L8.5 51.8 L1.2 57.5 Z"),
        region(Muscle.MID_BACK, "M1.2 59.3 L8.8 53.2 L16.8 47 L24.5 44.7 L24.3 49.4 Q17.2 54.9 13.2 62.6 Q9.4 70.6 6 78.7 L1.2 89.8 Z"),
        region(Muscle.ROTATOR_CUFF, "M22.8 50.7 Q24.7 55.2 29 60 L25.4 61.8 Q19.7 61 14.2 66.1 Q16.6 57.3 22.8 50.7 Z"),
        region(Muscle.REAR_DELT, "M24.2 43 Q30.2 41.5 34.8 48.6 Q34.5 55.8 33.7 64.7 L31.5 69 Q31 62.1 27.6 57.9 Q23.3 53.7 23.1 49.7 Z"),
        region(Muscle.SIDE_DELT, "M34.7 49.4 Q38.6 56.1 38.3 62.6 L39.3 67.3 Q36.4 67.6 33.5 69.9 Q33.9 64.4 34.8 58 Z"),
        region(Muscle.LATS, "M24.8 62.8 L28.5 62.1 Q25.7 69.3 23.8 75.5 Q21.4 83.7 19.6 90.1 Q17.4 97.2 16.9 103.6 Q11.9 102.4 8.6 107.7 L5.8 112.1 Q6.8 103.4 8.7 94 L10.4 81.5 L13.4 67.6 Q18.4 62.2 24.8 62.8 Z"),
        region(Muscle.SPINAL_ERECTORS, "M2.6 88.9 L7.9 76.2 Q9.4 81.5 7.8 91.1 Q5.6 104 4.8 111 Q4.2 115.1 1.3 120.6 Q1.8 110.3 1.3 105.3 Q.8 96 2.6 88.9 Z"),
        region(Muscle.TRICEPS, "M30.2 65.5 Q32.1 71.1 34.1 71 Q36.7 69.4 39.3 69.1 Q42.8 77.4 42.9 84.1 Q42.5 90 40.9 93.2 L39.9 98.4 Q38.5 92 36.8 88.2 Q33.3 85.2 31.9 80.5 Q30 74.9 30.2 65.5 Z"),
        region(Muscle.BRACHIALIS, "M42.5 87.8 Q44.1 92.9 44.9 96.9 L43.2 98.1 L41.6 96.6 Z"),
        region(Muscle.BRACHIORADIALIS, "M44.9 98 Q50.6 103.3 51.4 115 Q52 124.3 53.2 131.3 Q49.1 118 45.3 115.1 Q43.1 107.9 43.8 101.6 Z"),
        region(Muscle.GLUTE_MED_MIN, "M16.6 106.1 Q18.5 112.1 21.1 119.2 Q24.1 126.5 24.4 131.9 Q20.6 124.1 15.1 121.7 Q12.1 119.5 8.8 118.3 Q11.5 110.9 16.6 106.1 Z"),
        region(Muscle.GLUTE_MAX, "M7.9 119.5 Q15.7 121 21.1 128.2 Q25.2 133.1 24.7 141.6 Q23.4 148.4 17.4 151.1 Q8.6 154.8 2.2 149.5 Q.8 145.7 .8 139.5 Q1.2 130 7.9 119.5 Z"),
        region(Muscle.HAMSTRINGS, "M11.4 153.3 Q17.8 153.4 23.9 146.6 Q24.2 158.9 20.6 173.7 L17.4 190.9 L18.4 199 Q15.1 194.7 13.5 190 L10.9 179.7 Q9.4 168.7 11.4 153.3 Z"),
        region(Muscle.HAMSTRINGS, "M6.7 152.1 L10.4 153.5 Q8.8 164.6 9.5 174.9 Q11.1 184.7 10.2 190.5 L7.2 197.5 Q7.4 190.6 6.6 182.2 L4.3 167.6 Q3.2 157.8 6.7 152.1 Z"),
        region(Muscle.ADDUCTORS, "M2 151.4 L5.5 152.5 Q3.5 159.5 4 164.3 L6.1 181.7 Q3.6 172.9 2.2 162 Q1.6 156.6 2 151.4 Z"),
        region(Muscle.GASTROCNEMIUS, "M10.3 207.7 Q14 208.8 14.1 216.8 Q14.9 225.3 12.3 233.7 Q10.8 238.1 7.1 241.8 Q4.6 239.4 4.8 230.5 Q5 221.7 7.5 214.3 Z"),
        region(Muscle.GASTROCNEMIUS, "M16.2 206.8 Q19.4 211.2 20.1 218.3 Q23 226.9 21.2 234 Q19.3 239.5 15.6 241.6 Q14.2 239.9 13.7 237.6 Q16.3 228.2 15.2 218.8 Q14.7 212.1 16.2 206.8 Z"),
        region(Muscle.SOLEUS, "M5.4 240.8 Q8.5 244.7 12.3 238.1 L13.7 244.7 Q16.6 244.6 20.6 238.6 Q20.1 246.4 17.1 253.7 Q14.5 259.2 13.6 266.6 L12.2 271.6 Q12.3 256.6 10.2 255.3 Q7.2 254.2 5.4 240.8 Z"),
    ),
    details = listOf(
        path("M.6 29.4 Q4.4 30.7 8.6 25.3 M1.1 37.5 Q2.2 41.8 1.1 47.4 M1.1 61 Q4 54.8 9 49.7"),
        path("M15.3 50.4 Q19 47.3 23.5 46.2 M16 66.5 Q20.1 62.2 25 62.1 M33 72 Q37 78.7 37.3 85.7"),
        path("M41 99.7 Q42 100.5 44.1 99.3 M40 104.1 Q43.8 113.3 47.5 118.8 Q50.8 126.8 50.6 133.8 M45.7 136.7 Q49.3 137.3 53.7 135.6"),
        path("M1.2 121.3 Q2.8 117.5 5.3 114.4 M.7 130.8 L.7 143 M1.8 149 Q3.3 150.7 5.2 151.4 M9.9 189.4 Q12.9 193.5 15.1 200.3"),
        path("M6.6 200.1 Q10.6 203.4 16.4 200.8 M11.9 251.7 Q13.1 258.5 12.5 264.2 L11.5 273.9 M8.3 273.7 Q10.5 276.4 13.6 275.4 M15.5 276.1 Q18.4 278.2 19.7 278.5"),
    ),
)
