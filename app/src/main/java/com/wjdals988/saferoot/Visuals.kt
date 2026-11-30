package com.wjdals988.saferoot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wjdals988.saferoot.data.FacilityType

internal val Ink = Color(0xFF1E332E)
internal val Paper = Color(0xFFFDFEF9)
internal val Porcelain = Color(0xFFF7F8F3)
internal val NightCanvas = Color(0xFF232B2E)
internal val NightSurface = Color(0xFF2F373A)
internal val MapDayPaper = Porcelain
internal val MapNightPaper = NightCanvas
internal val StandardRouteOnPaper = Color(0xFF006B60)
internal val AlternateRouteOnPaper = Color(0xFF8C4F18)
internal val StandardRoute = Color(0xFF8CD8C7)
internal val AlternateRoute = Color(0xFFF6C981)
internal val Amber = Color(0xFFF8CF87)
internal val BrandWash = Color(0xFFE0F1EA)
internal val QuietLight = Color(0xFFC3CFCC)
internal val Emergency = Color(0xFF9E332B)
internal val FacilityClusterFill = Color(0xFF284C44)
internal val FacilityClusterRing = Color(0xFFBDE2D7)
internal val InactiveRouteOnPaper = Color(0xFF465B55)
private val BrandInk = StandardRouteOnPaper
private val BrandLight = StandardRoute
private val QuietInk = Color(0xFF4D615C)
private val CurrentLocation = Color(0xFF246187)
private val CameraTint = Color(0xFFD7DDE9)
private val PoliceTint = Color(0xFFB9D8E6)
private val BellTint = Color(0xFFF4C2B7)
private val HelpPlaceTint = Color(0xFFB5DECA)

internal enum class Glyph {
    Search, Location, Layers, Route, Share, Phone, Close, Arrow, Plus, Minus, Refresh,
    Camera, Light, Police, Bell, SafePlace, Info, Pin, Check, Back, Map, More, History,
}

internal val FacilityType.tint: Color
    get() = when (this) {
        FacilityType.CCTV -> CameraTint
        FacilityType.LIGHT -> Amber
        FacilityType.POLICE -> PoliceTint
        FacilityType.BELL -> BellTint
        FacilityType.SAFE_PLACE -> HelpPlaceTint
    }

internal val FacilityType.glyph: Glyph
    get() = when (this) {
        FacilityType.CCTV -> Glyph.Camera
        FacilityType.LIGHT -> Glyph.Light
        FacilityType.POLICE -> Glyph.Police
        FacilityType.BELL -> Glyph.Bell
        FacilityType.SAFE_PLACE -> Glyph.SafePlace
    }

@Composable
internal fun BamgilTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = BrandLight,
        onPrimary = Ink,
        primaryContainer = Color(0xFF26483F),
        onPrimaryContainer = BrandWash,
        secondary = QuietLight,
        onSecondary = Ink,
        secondaryContainer = NightSurface,
        onSecondaryContainer = QuietLight,
        tertiary = AlternateRoute,
        onTertiary = Ink,
        tertiaryContainer = Color(0xFF553D26),
        onTertiaryContainer = Amber,
        background = NightCanvas,
        onBackground = Paper,
        surface = NightCanvas,
        surfaceVariant = NightSurface,
        onSurface = Paper,
        onSurfaceVariant = QuietLight,
        surfaceContainerLow = Color(0xFF293235),
        surfaceContainer = NightSurface,
        surfaceContainerHigh = Color(0xFF363F42),
        surfaceContainerHighest = Color(0xFF404A4B),
        inverseSurface = Porcelain,
        inverseOnSurface = Ink,
        inversePrimary = BrandInk,
        outline = Color(0xFF889993),
        outlineVariant = Color(0xFF465452),
        error = Color(0xFFFFB4A9),
        onError = Color(0xFF561C18),
    ) else lightColorScheme(
        primary = BrandInk,
        onPrimary = Paper,
        primaryContainer = BrandWash,
        onPrimaryContainer = Color(0xFF004B40),
        secondary = QuietInk,
        onSecondary = Paper,
        secondaryContainer = BrandWash,
        onSecondaryContainer = Ink,
        tertiary = AlternateRouteOnPaper,
        onTertiary = Paper,
        tertiaryContainer = Color(0xFFF8E8CE),
        onTertiaryContainer = Color(0xFF5F390F),
        background = Porcelain,
        onBackground = Ink,
        surface = Paper,
        surfaceVariant = Color(0xFFEAF0EC),
        onSurface = Ink,
        onSurfaceVariant = QuietInk,
        surfaceContainerLow = Porcelain,
        surfaceContainer = Color(0xFFEDF2EC),
        surfaceContainerHigh = Color(0xFFE6EEE7),
        surfaceContainerHighest = Color(0xFFDFE8E1),
        inverseSurface = NightSurface,
        inverseOnSurface = Paper,
        inversePrimary = BrandLight,
        outline = Color(0xFF657A72),
        outlineVariant = Color(0xFFCDD9D1),
        error = Emergency,
        onError = Paper,
    )
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(
            headlineSmall = type(27, 34, FontWeight.Bold),
            titleLarge = type(21, 29, FontWeight.Bold),
            titleMedium = type(17, 24, FontWeight.SemiBold),
            bodyLarge = type(16, 24),
            bodyMedium = type(14, 21),
            labelLarge = type(14, 20, FontWeight.SemiBold),
            labelMedium = type(12, 17, FontWeight.Medium),
        ),
        content = content,
    )
}

private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
)

@Composable
internal fun Mark(
    glyph: Glyph,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    val image = remember(glyph, tint) { glyphBitmap(glyph, tint.toArgb()).asImageBitmap() }
    Image(image, contentDescription = null, modifier = modifier.size(size))
}

internal fun facilityBitmap(type: FacilityType, pixels: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
    bitmap.density = (pixels * 160f / 36f).toInt()
    val canvas = Canvas(bitmap)
    canvas.scale(pixels / 36f, pixels / 36f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val tail = Path().apply {
        moveTo(12.8f, 27f)
        lineTo(18f, 34.5f)
        lineTo(23.2f, 27f)
        close()
    }
    paint.color = Ink.toArgb()
    paint.style = Paint.Style.FILL_AND_STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeWidth = 2.2f
    canvas.drawPath(tail, paint)
    paint.style = Paint.Style.FILL
    canvas.drawCircle(18f, 17f, 15.5f, paint)
    paint.color = type.tint.toArgb()
    canvas.drawCircle(18f, 17f, 13.2f, paint)
    canvas.drawPath(tail, paint)
    canvas.translate(7f, 6f)
    canvas.scale(22f / 24, 22f / 24)
    drawGlyph(canvas, type.glyph, Ink.toArgb())
    return bitmap
}

internal enum class PositionMarker { CURRENT, START, DESTINATION, FOCUS }

internal fun positionMarkerBitmap(marker: PositionMarker, pixels: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
    bitmap.density = (pixels * 160f / 28f).toInt()
    val canvas = Canvas(bitmap)
    canvas.scale(pixels / 28f, pixels / 28f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    when (marker) {
        PositionMarker.CURRENT -> {
            paint.color = CurrentLocation.toArgb()
            paint.alpha = 62
            canvas.drawCircle(14f, 14f, 13f, paint)
            paint.color = Paper.toArgb()
            canvas.drawCircle(14f, 14f, 8.5f, paint)
            paint.color = CurrentLocation.toArgb()
            canvas.drawCircle(14f, 14f, 6.5f, paint)
        }
        PositionMarker.START, PositionMarker.DESTINATION, PositionMarker.FOCUS -> {
            val pin = Path().apply {
                moveTo(14f, 26f)
                cubicTo(10.3f, 21.9f, 3.2f, 16.7f, 3.2f, 11.5f)
                cubicTo(3.2f, 5.4f, 8.1f, 1.6f, 14f, 1.6f)
                cubicTo(19.9f, 1.6f, 24.8f, 5.4f, 24.8f, 11.5f)
                cubicTo(24.8f, 16.7f, 17.7f, 21.9f, 14f, 26f)
                close()
            }
            paint.color = when (marker) {
                PositionMarker.START -> StandardRouteOnPaper
                PositionMarker.DESTINATION -> AlternateRouteOnPaper
                else -> BrandInk
            }.toArgb()
            canvas.drawPath(pin, paint)
            paint.color = Paper.toArgb()
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 2f
            canvas.drawPath(pin, paint)
            paint.style = Paint.Style.FILL
            if (marker == PositionMarker.FOCUS) {
                canvas.drawCircle(14f, 11.25f, 3.5f, paint)
            } else {
                paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = 11f
                canvas.drawText(if (marker == PositionMarker.START) "출" else "도",
                    14f, 11f - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }
    }
    return bitmap
}

internal fun clusterCountBitmap(count: Int, density: Float): Bitmap {
    val pixels = (28f * density).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
    bitmap.density = (density * 160f).toInt()
    val canvas = Canvas(bitmap)
    val center = pixels / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Paper.toArgb()
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        textSize = (if (count >= 1000) 8.5f else 11f) * density
    }
    canvas.drawText(count.toString(), center, center - (paint.ascent() + paint.descent()) / 2f, paint)
    return bitmap
}

private fun glyphBitmap(glyph: Glyph, argb: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(3f, 3f)
    drawGlyph(canvas, glyph, argb)
    return bitmap
}

private fun drawGlyph(canvas: Canvas, glyph: Glyph, argb: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    fun line(vararg coordinates: Float) {
        val path = Path().apply {
            moveTo(coordinates[0], coordinates[1])
            for (i in 2 until coordinates.size step 2) lineTo(coordinates[i], coordinates[i + 1])
        }
        canvas.drawPath(path, paint)
    }
    fun circle(x: Float, y: Float, radius: Float) = canvas.drawCircle(x, y, radius, paint)
    fun rect(left: Float, top: Float, right: Float, bottom: Float, radius: Float = 2f) =
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)

    when (glyph) {
        Glyph.Map -> {
            line(3f, 5f, 9f, 3f, 15f, 5f, 21f, 3f, 21f, 19f, 15f, 21f, 9f, 19f, 3f, 21f, 3f, 5f)
            line(9f, 3f, 9f, 19f)
            line(15f, 5f, 15f, 21f)
        }
        Glyph.More -> {
            paint.style = Paint.Style.FILL
            circle(5f, 12f, 1.65f)
            circle(12f, 12f, 1.65f)
            circle(19f, 12f, 1.65f)
        }
        Glyph.History -> {
            canvas.drawArc(4f, 4f, 20f, 20f, -145f, 305f, false, paint)
            line(3.5f, 4f, 3.5f, 9f, 8.5f, 9f)
            line(12f, 7.5f, 12f, 12f, 15f, 13.5f)
        }
        Glyph.Search -> {
            circle(10.3f, 10.3f, 5.8f)
            line(14.6f, 14.6f, 20f, 20f)
        }
        Glyph.Location -> {
            circle(12f, 12f, 7f)
            circle(12f, 12f, 2.2f)
            line(12f, 2.5f, 12f, 5f)
            line(12f, 19f, 12f, 21.5f)
            line(2.5f, 12f, 5f, 12f)
            line(19f, 12f, 21.5f, 12f)
        }
        Glyph.Layers -> {
            line(3f, 9f, 12f, 4f, 21f, 9f, 12f, 14f, 3f, 9f)
            line(3f, 13f, 12f, 18f, 21f, 13f)
            line(3f, 17f, 12f, 22f, 21f, 17f)
        }
        Glyph.Route -> {
            circle(5.5f, 17.5f, 2.5f)
            circle(18.5f, 6.5f, 2.5f)
            val path = Path().apply {
                moveTo(8f, 17.5f)
                lineTo(15.5f, 17.5f)
                cubicTo(20.5f, 17.5f, 20.5f, 11.5f, 15.5f, 11.5f)
                lineTo(9f, 11.5f)
                cubicTo(5f, 11.5f, 5f, 6.5f, 9f, 6.5f)
                lineTo(16f, 6.5f)
            }
            canvas.drawPath(path, paint)
        }
        Glyph.Share -> {
            circle(5.5f, 12f, 2.5f)
            circle(18f, 5f, 2.5f)
            circle(18f, 19f, 2.5f)
            line(7.8f, 10.7f, 15.7f, 6.3f)
            line(7.8f, 13.3f, 15.7f, 17.7f)
        }
        Glyph.Phone -> {
            val path = Path().apply {
                moveTo(5f, 3.5f)
                lineTo(8.5f, 3.5f)
                lineTo(10.3f, 8f)
                lineTo(7.9f, 10f)
                quadTo(10f, 14f, 14f, 16.1f)
                lineTo(16f, 13.7f)
                lineTo(20.5f, 15.5f)
                lineTo(20.5f, 19f)
                quadTo(20.5f, 21f, 18.5f, 21f)
                quadTo(7f, 20f, 3f, 8f)
                quadTo(2f, 4f, 5f, 3.5f)
                close()
            }
            canvas.drawPath(path, paint)
        }
        Glyph.Close -> {
            line(6f, 6f, 18f, 18f)
            line(18f, 6f, 6f, 18f)
        }
        Glyph.Arrow -> line(9f, 5f, 16f, 12f, 9f, 19f)
        Glyph.Back -> line(15f, 5f, 8f, 12f, 15f, 19f)
        Glyph.Plus -> {
            line(5f, 12f, 19f, 12f)
            line(12f, 5f, 12f, 19f)
        }
        Glyph.Minus -> line(5f, 12f, 19f, 12f)
        Glyph.Refresh -> {
            canvas.drawArc(4.4f, 4.4f, 19.6f, 19.6f, 38f, 302f, false, paint)
            line(19.2f, 5f, 19.2f, 9.4f, 14.8f, 9.4f)
        }
        Glyph.Camera -> {
            rect(3f, 6.5f, 15f, 17.5f)
            line(15f, 10f, 21f, 7.5f, 21f, 16.5f, 15f, 14f)
        }
        Glyph.Light -> {
            line(8f, 21f, 8f, 9f, 10f, 5f, 14f, 4f, 17f, 5f, 18f, 8f, 12f, 8f)
            line(14.5f, 11f, 14f, 13f)
            line(18.5f, 11f, 20f, 13f)
            line(5f, 21f, 11f, 21f)
        }
        Glyph.Police -> {
            line(12f, 3f, 20f, 6f, 19f, 14f, 16f, 18f, 12f, 21f, 8f, 18f, 5f, 14f, 4f, 6f, 12f, 3f)
            line(9f, 12f, 11f, 14f, 15f, 10f)
        }
        Glyph.Bell -> {
            val path = Path().apply {
                moveTo(5f, 17f)
                quadTo(7f, 14f, 7f, 10f)
                cubicTo(7f, 3f, 17f, 3f, 17f, 10f)
                quadTo(17f, 14f, 19f, 17f)
                close()
            }
            canvas.drawPath(path, paint)
            canvas.drawArc(10f, 17.5f, 14f, 21.5f, 0f, 180f, false, paint)
        }
        Glyph.SafePlace -> {
            line(3f, 10.5f, 12f, 4f, 21f, 10.5f, 19f, 10.5f, 19f, 20f, 5f, 20f, 5f, 10.5f)
            line(12f, 11.5f, 12f, 17f)
            line(9.25f, 14.25f, 14.75f, 14.25f)
        }
        Glyph.Info -> {
            circle(12f, 12f, 9f)
            line(12f, 11f, 12f, 16f)
            paint.style = Paint.Style.FILL
            circle(12f, 7.8f, 1f)
        }
        Glyph.Pin -> {
            val path = Path().apply {
                moveTo(12f, 21f)
                cubicTo(10f, 18f, 5f, 13.5f, 5f, 9.5f)
                cubicTo(5f, 1f, 19f, 1f, 19f, 9.5f)
                cubicTo(19f, 13.5f, 14f, 18f, 12f, 21f)
                close()
            }
            canvas.drawPath(path, paint)
            circle(12f, 9f, 2.2f)
        }
        Glyph.Check -> line(5f, 12f, 10f, 17f, 20f, 7f)
    }
}
