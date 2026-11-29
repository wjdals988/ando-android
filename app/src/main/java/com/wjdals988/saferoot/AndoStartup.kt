package com.wjdals988.saferoot

import android.animation.ValueAnimator
import android.graphics.drawable.AnimatedVectorDrawable
import android.view.View
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnPreDraw
import kotlinx.coroutines.delay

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
    val animate = remember { ValueAnimator.areAnimatorsEnabled() }
    val currentOnFinished = rememberUpdatedState(onFinished)
    val opacity = remember { Animatable(1f) }
    val hostView = LocalView.current
    var readyToDraw by remember { mutableStateOf(false) }
    DisposableEffect(hostView) {
        val firstDraw = hostView.doOnPreDraw { readyToDraw = true }
        onDispose { firstDraw.removeListener() }
    }
    LaunchedEffect(readyToDraw) {
        if (!readyToDraw) return@LaunchedEffect
        delay(420L)
        if (animate) opacity.animateTo(0f, tween(durationMillis = 105))
        currentOnFinished.value()
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = opacity.value }
            .background(colorResource(R.color.bamgil_ink))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(width = 150.dp, height = 93.dp), contentAlignment = Alignment.Center) {
                Image(
                    painterResource(R.drawable.ic_bamgil), contentDescription = null,
                    modifier = Modifier.requiredSize(160.dp), alpha = if (animate) 0.23f else 1f,
                )
                if (animate) AndroidView(
                    factory = { context ->
                        ImageView(context).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setImageResource(R.drawable.bamgil_launch_animated)
                            doOnPreDraw { (drawable as? AnimatedVectorDrawable)?.start() }
                        }
                    },
                    modifier = Modifier.requiredSize(160.dp),
                )
            }
            Text(stringResource(R.string.app_name), color = Paper, style = MaterialTheme.typography.headlineSmall)
        }
    }
}
