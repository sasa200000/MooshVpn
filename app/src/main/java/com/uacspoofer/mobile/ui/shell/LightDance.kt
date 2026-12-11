package com.uacspoofer.mobile.ui.shell

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * «رقص نور» — the signature light dance.
 *
 * Every colour is a full-spectrum hue that advances once per second, so a halo visibly
 * changes colour each second without recomposing anything: the phase is read in the draw
 * phase only. Before the tunnel is up the connect button stays canary yellow.
 */

/** Canary yellow: the light dance's idle colour before the tunnel comes up. */
internal val CanaryYellow = Color(0xFFFFE100)

/**
 * The light dance's shared per-second phase, provided once by the shell so every halo on a
 * screen reads the SAME tick (they change colour together, as one display).
 */
internal data class DanceContext(val enabled: Boolean, val phase: State<Float>, val wave: Boolean)

internal val LocalLightDance = staticCompositionLocalOf {
    DanceContext(enabled = false, phase = mutableStateOf(0f), wave = false)
}

/** A hue from [fraction] (any real number; the fractional part picks the hue). */
internal fun rainbowColor(fraction: Float): Color {
    val f = fraction - kotlin.math.floor(fraction)
    return Color(android.graphics.Color.HSVToColor(floatArrayOf((f * 360f) % 360f, 0.78f, 1f)))
}

/**
 * A phase that advances 0 -> 1 once per second while [active]. Reads in the draw phase, so a
 * tick never recomposes the tree.
 */
@Composable
internal fun rememberDancePhase(active: Boolean): State<Float> {
    if (!active) return remember { mutableStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "light-dance")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart),
        label = "dance-phase",
    )
}

/** A slow scroll used by the sea-wave graph so it keeps moving between colour steps. */
@Composable
internal fun rememberWaveScroll(active: Boolean): State<Float> {
    if (!active) return remember { mutableStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "dance-wave")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave-scroll",
    )
}

/** Draws the layered rainbow halo around the current bounds. Colour cycles with [phase]. */
private fun DrawScope.danceHalo(phase: Float, cornerRadius: Float, stroke: Float, spread: Float, alphaScale: Float) {
    for (i in 0 until 5) {
        val t = i / 5f
        val inset = -spread * t
        drawRoundRect(
            color = rainbowColor(phase + t * 0.2f).copy(alpha = alphaScale * (1f - t)),
            topLeft = Offset(inset, inset),
            size = Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)),
            cornerRadius = CornerRadius((cornerRadius - inset).coerceAtLeast(0f)),
            style = Stroke(stroke * (1f - t * 0.55f), cap = StrokeCap.Round),
        )
    }
}

/**
 * Wraps a card so a rainbow halo pulses around its edge, changing colour every second.
 * The halo is drawn outside the layout bounds; put the card's own background inside [content].
 */
@Composable
internal fun DanceCard(
    phase: State<Float>,
    modifier: Modifier = Modifier,
    cornerDp: Dp = 16.dp,
    strokeDp: Dp = 2.4.dp,
    spreadDp: Dp = 9.dp,
    alpha: Float = 0.55f,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier) {
        if (enabled) {
            Canvas(Modifier.matchParentSize().graphicsLayer { clip = false }) {
                danceHalo(phase.value, cornerDp.toPx(), strokeDp.toPx(), spreadDp.toPx(), alpha)
            }
        }
        content()
    }
}

/**
 * The connect button's ring: canary yellow before the tunnel is up, a rainbow that steps
 * colour once per second once connected. Clear (transparent) while the dance is off.
 */
@Composable
internal fun DanceRing(
    enabled: Boolean,
    connected: Boolean,
    phase: State<Float>,
    modifier: Modifier = Modifier,
    strokeDp: Dp = 3.dp,
) {
    if (!enabled) return
    Canvas(modifier.graphicsLayer { clip = false }) {
        val s = strokeDp.toPx()
        val r = size.minDimension / 2f - s
        if (connected) {
            for (i in 0 until 3) {
                val t = i / 3f
                drawCircle(
                    color = rainbowColor(phase.value + t * 0.33f).copy(alpha = 0.85f * (1f - t * 0.6f)),
                    radius = r - t * s * 2.2f,
                    style = Stroke(s * (1f - t * 0.5f), cap = StrokeCap.Round),
                )
            }
        } else {
            drawCircle(color = CanaryYellow.copy(alpha = 0.9f), radius = r, style = Stroke(s, cap = StrokeCap.Round))
            drawCircle(color = CanaryYellow.copy(alpha = 0.28f), radius = r + s * 1.6f, style = Stroke(s * 0.6f))
        }
    }
}

/**
 * Live «موج دریا»: a sea-wave graph that rolls up and down and changes colour every second.
 * Amplitude follows real traffic when rates are supplied.
 */
@Composable
internal fun LightDanceWave(
    phase: State<Float>,
    modifier: Modifier = Modifier,
    downloadBps: Long = 0L,
    uploadBps: Long = 0L,
    emphasise: Boolean = true,
) {
    val scroll = rememberWaveScroll(true)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val p = phase.value
        val s = scroll.value

        fun amplitude(bps: Long): Float {
            if (!emphasise) return 0.45f
            return (0.35f + (bps / 1_048_576f).coerceIn(0f, 1f) * 0.65f)
        }

        fun wave(mid: Float, ampScale: Float, colour: Color) {
            val amp = h * 0.19f * ampScale
            val path = Path()
            path.moveTo(0f, mid)
            var x = 0f
            val step = 3f
            while (x <= w) {
                val y = mid + sin((x / w) * 4f * PI.toFloat() + s) * amp * fadeEdges(x, w) * (0.6f + 0.4f * sin(s * 0.7f))
                path.lineTo(x, y)
                x += step
            }
            drawPath(path, colour, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }

        wave(h * 0.36f, amplitude(downloadBps), rainbowColor(p))
        wave(h * 0.66f, amplitude(uploadBps), rainbowColor(p + 0.5f))
    }
}

/** A wave tapers toward both edges so it reads as water rather than a flat line. */
private fun fadeEdges(x: Float, w: Float): Float {
    val c = w / 2f
    val d = kotlin.math.abs(x - c) / (c.coerceAtLeast(1f))
    return (1f - d * 0.55f).coerceIn(0.25f, 1f)
}
