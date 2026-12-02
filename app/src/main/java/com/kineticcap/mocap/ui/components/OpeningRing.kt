package com.kineticcap.mocap.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kineticcap.mocap.ui.theme.KineticPalette
import kotlinx.coroutines.delay
import kotlin.math.sin

private const val OPENING_WORD = "KineticCap"

/**
 * The splash ring is already in the center. It eases downward, and the name
 * walks into the place the ring just left.
 */
@Composable
fun OpeningRing(onFinished: () -> Unit) {
    val context = LocalContext.current
    val reduceMotion = remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }
    val drop = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val walk = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            delay(700)
            onFinished()
            return@LaunchedEffect
        }
        delay(360)
        drop.animateTo(1f, tween(durationMillis = 780, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        delay(620)
        walk.animateTo(1f, tween(durationMillis = 1200, easing = FastOutSlowInEasing))
        delay(520)
        onFinished()
    }

    val paper = KineticPalette.CalibrationChalk.toArgb()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("opening_ring")
            .background(KineticPalette.ObsidianSlate)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val origin = Offset(size.width / 2f, size.height / 2f)
            val ringCenter = origin + Offset(0f, drop.value * 176.dp.toPx())
            val ringRadius = 46.dp.toPx()
            val stroke = 5.dp.toPx()
            drawArc(
                color = KineticPalette.CalibrationChalk,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(ringCenter.x - ringRadius, ringCenter.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawCircle(
                color = KineticPalette.SagittalTeal,
                radius = 5.dp.toPx(),
                center = Offset(ringCenter.x, ringCenter.y - ringRadius)
            )

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = paper
                textSize = 52.dp.toPx()
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            val letters = OPENING_WORD.toList()
            val gap = 3.dp.toPx()
            val advances = letters.map { paint.measureText(it.toString()) + gap }
            val total = advances.sum() - gap
            var cursor = origin.x - total / 2f
            val baseline = origin.y + paint.textSize * 0.32f
            val joints = ArrayList<Offset>(letters.size)

            letters.forEachIndexed { index, letter ->
                val slot = ((walk.value - index * 0.04f) / 0.28f).coerceIn(0f, 1f)
                val eased = slot * slot * (3f - 2f * slot)
                val sway = sin(index * 0.85f) * (1f - eased)
                val x = cursor + advances[index] / 2f
                val y = baseline + (1f - eased) * 72.dp.toPx() + sway * 18.dp.toPx()
                joints += Offset(x, y - paint.textSize * 0.72f)
                cursor += advances[index]
                if (eased <= 0.02f) return@forEachIndexed

                if (index > 0) {
                    drawLine(
                        color = KineticPalette.MutedSteel.copy(alpha = eased),
                        start = joints[index - 1],
                        end = joints[index],
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(
                        color = if (index % 2 == 0) KineticPalette.SagittalTeal else KineticPalette.ContralateralAmber,
                        radius = 3.5.dp.toPx(),
                        center = joints[index],
                        alpha = eased
                    )
                }
                drawIntoCanvas { canvas ->
                    paint.alpha = (eased * 255f).toInt().coerceIn(0, 255)
                    canvas.nativeCanvas.save()
                    canvas.nativeCanvas.rotate(sway * 14f, x, y)
                    canvas.nativeCanvas.drawText(letter.toString(), x, y, paint)
                    canvas.nativeCanvas.restore()
                }
            }
        }
    }
}
