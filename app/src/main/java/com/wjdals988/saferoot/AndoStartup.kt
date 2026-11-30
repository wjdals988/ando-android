package com.wjdals988.saferoot

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.doOnPreDraw

private const val MAP_VIEWPORT = 360f
private const val TRACE_END_MS = 493f
private const val ARRIVAL_END_MS = 620f
private const val DISSOLVE_START_MS = 589f
private const val END_MS = 735f
private val TraceEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

@Composable
internal fun AndoStartup(visible: Boolean, onFinished: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        val contentSemantics = if (visible) Modifier.clearAndSetSemantics {} else Modifier
        Box(Modifier.fillMaxSize().then(contentSemantics)) { content() }
        if (visible) Intro(onFinished)
    }
}

@Composable
private fun Intro(onFinished: () -> Unit) {
    val hostView = LocalView.current
    val motionScale = remember(hostView) {
        if (!ValueAnimator.areAnimatorsEnabled()) 0f
        else Settings.Global.getFloat(
            hostView.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ).coerceIn(0f, 1f)
    }
    val animate = motionScale > 0f
    val currentOnFinished = rememberUpdatedState(onFinished)
    val elapsed = remember { mutableFloatStateOf(if (animate) 0f else ARRIVAL_END_MS) }
    var firstFrameReady by remember { mutableStateOf(false) }

    DisposableEffect(hostView) {
        val listener = hostView.doOnPreDraw { firstFrameReady = true }
        onDispose { listener.removeListener() }
    }
    LaunchedEffect(firstFrameReady) {
        if (!firstFrameReady) return@LaunchedEffect
        val start = withFrameNanos { it }
        if (animate) {
            while (elapsed.floatValue < END_MS) {
                elapsed.floatValue = withFrameNanos { frame ->
                    ((frame - start) / (1_000_000f * motionScale)).coerceAtMost(END_MS)
                }
            }
        }
        currentOnFinished.value()
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer {
                alpha = if (animate) 1f - phase(elapsed.floatValue, DISSOLVE_START_MS, END_MS) else 1f
            }
            .background(colorResource(R.color.ando_launch_background))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .safeDrawingPadding(),
    ) {
        val mapSize = minOf(maxWidth * 0.96f, maxHeight * 0.57f, 420.dp).coerceAtLeast(0.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center).padding(bottom = 18.dp),
        ) {
            StartupMap({ elapsed.floatValue }, Modifier.size(mapSize))
            Text(
                stringResource(R.string.app_name),
                color = Ink,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 45.sp, lineHeight = 51.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.7).sp,
                ),
            )
        }
        Text(
            "© OpenStreetMap contributors",
            color = colorResource(R.color.ando_launch_caption),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        )
    }
}

@Composable
private fun StartupMap(elapsed: () -> Float, modifier: Modifier = Modifier) {
    val routeData = stringResource(R.string.ando_launch_route_path)
    val routeColor = colorResource(R.color.ando_route_teal)
    val lampColor = colorResource(R.color.ando_lamp_amber)
    Box(modifier) {
        Image(
            painterResource(R.drawable.ando_launch_map),
            contentDescription = null,
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edgeMask = Brush.radialGradient(
                        0f to Color.White,
                        0.55f to Color.White,
                        0.82f to Color.White.copy(alpha = 0.54f),
                        1f to Color.Transparent,
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = (size.minDimension * 0.50f).coerceAtLeast(1f),
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(edgeMask, blendMode = BlendMode.DstIn)
                    }
                },
        )
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                val route = PathParser().parsePathString(routeData).toPath()
                val measure = PathMeasure().apply { setPath(route, forceClosed = false) }
                val start = measure.getPosition(0f)
                val end = measure.getPosition(measure.length)
                val stroke = Path()
                val routeStroke = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val haloStroke = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    val time = elapsed()
                    // Draw by arc length to keep the travel direction legible even on short blocks.
                    val progress = 0.06f + 0.94f * TraceEaseOut.transform(phase(time, 0f, TRACE_END_MS))
                    val arrival = phase(time, TRACE_END_MS - 40f, ARRIVAL_END_MS)
                    val distance = measure.length * progress
                    stroke.reset()
                    measure.getSegment(0f, distance, stroke, startWithMoveTo = true)
                    scale(size.width / MAP_VIEWPORT, size.height / MAP_VIEWPORT, pivot = Offset.Zero) {
                        drawPath(stroke, routeColor.copy(alpha = 0.16f), style = haloStroke)
                        drawPath(stroke, routeColor, style = routeStroke)
                        drawCircle(routeColor, radius = 3.1f, center = start)
                        if (arrival <= 0f) {
                            drawCircle(routeColor, radius = 3.9f, center = measure.getPosition(distance))
                        } else {
                            val pulseRadius = 8f + 11f * TraceEaseOut.transform(arrival)
                            drawCircle(
                                lampColor.copy(alpha = 0.42f * (1f - arrival)),
                                radius = pulseRadius, center = end, style = Stroke(width = 1.25f),
                            )
                            drawCircle(lampColor.copy(alpha = 0.20f), radius = 9.5f, center = end)
                            drawCircle(lampColor, radius = 4.4f + 1.3f * arrival, center = end)
                        }
                    }
                }
            },
        )
    }
}

private fun phase(value: Float, start: Float, end: Float): Float =
    ((value - start) / (end - start)).coerceIn(0f, 1f)
