package com.wjdals988.saferoot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

internal data class MapScale(val meters: Int, val widthDp: Float)

// Both map providers are north-up, untilted Mercator maps. Use the visible span
// at the camera latitude so provider zoom conventions and display density cancel out.
internal fun mapScale(west: Double, east: Double, latitude: Double, widthDp: Float): MapScale? {
    if (!widthDp.isFinite() || widthDp <= 0 || latitude !in -85.1..85.1) return null
    val span = if (east < west) east + 360.0 - west else east - west
    if (!span.isFinite() || span <= 0 || span > 360) return null
    val metersPerDp = 6_378_137 * Math.toRadians(span) * cos(Math.toRadians(latitude)) / widthDp
    val budget = metersPerDp * minOf(72f, widthDp * 0.22f)
    if (budget < 1) return null
    val decade = 10.0.pow(floor(log10(budget)))
    val step = when {
        budget >= 5 * decade -> 5 * decade
        budget >= 2 * decade -> 2 * decade
        else -> decade
    }
    return MapScale(step.toInt(), (step / metersPerDp).toFloat())
}

@Composable
internal fun MapFooter(attribution: String?, viewport: Viewport?, mapWidth: Dp) {
    val colors = MaterialTheme.colorScheme
    val scale = viewport?.let { mapScale(it.west, it.east, it.center.latitude, mapWidth.value) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (attribution == null) 32.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(AndoSpace.gap), verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.weight(1f)) {
            if (attribution != null) Text(
                attribution, Modifier.background(colors.surface, RoundedCornerShape(topEnd = 8.dp))
                    .padding(horizontal = AndoSpace.gap, vertical = AndoSpace.tight),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
            )
        }
        if (scale != null) {
            val label = if (scale.meters >= 1000) "${scale.meters / 1000} km" else "${scale.meters} m"
            Column(
                Modifier.background(colors.surface, RoundedCornerShape(topStart = 8.dp))
                    .clearAndSetSemantics { contentDescription = "지도 축척 약 $label" }
                    .padding(horizontal = AndoSpace.inset, vertical = AndoSpace.tight),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(label, color = colors.onSurface, style = MaterialTheme.typography.labelMedium)
                Canvas(Modifier.width(scale.widthDp.dp).height(5.dp)) {
                    val stroke = 1.dp.toPx()
                    val x = stroke / 2
                    val y = size.height - x
                    drawLine(colors.onSurface, Offset(x, y), Offset(size.width - x, y), stroke)
                    drawLine(colors.onSurface, Offset(x, 0f), Offset(x, y), stroke)
                    drawLine(colors.onSurface, Offset(size.width - x, 0f), Offset(size.width - x, y), stroke)
                }
            }
        }
    }
}
