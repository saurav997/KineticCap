package com.kineticcap.mocap.ui.screens

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.lab.LabAxisScale
import com.kineticcap.mocap.lab.LabCatalog
import com.kineticcap.mocap.lab.LabFigure
import com.kineticcap.mocap.lab.LabFigureKind
import com.kineticcap.mocap.lab.LabProject
import com.kineticcap.mocap.lab.LabTimeScale
import com.kineticcap.mocap.lab.labFigure
import com.kineticcap.mocap.lab.labTickLabel
import com.kineticcap.mocap.lab.labTickPlaces
import com.kineticcap.mocap.lab.labTimeScale
import com.kineticcap.mocap.lab.labTurn
import com.kineticcap.mocap.lab.labYAxis
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.QuietTitleStyle
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle

@Composable
fun LabScreen(
    projects: List<LabProject>,
    selectedId: String?,
    lines: List<Pair<String, String>>,
    trace: List<Float>,
    sampleX: Float,
    sampleY: Float,
    sampleZ: Float,
    sampleW: Float,
    missing: String?,
    onPlay: (String) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val selected = selectedId?.let { LabCatalog.byId(it) }
    // The sensor runs only while this screen is shown and started: leaving the tab (by any route,
    // including the tour) or sending the app to the background stops it.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) onStop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onStop()
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvasBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("Lab", style = QuietTitleStyle, color = c.inkPrimary)
        Text(
            "Same units as a phone physics lab. +Z points out of the screen.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkSecondary
        )
        if (selected != null) {
            val turn = labTurn(LocalView.current.display?.rotation ?: Surface.ROTATION_0)
            val axis = remember(selected.id, trace) { labYAxis(selected.id, trace) }
            val time = remember(trace.size, selected.rateHz) { labTimeScale(trace.size, selected.rateHz) }
            val figure = labFigure(selected.id, sampleX, sampleY, sampleZ, sampleW, turn)
            InstrumentPanel(
                title = selected.title,
                lines = lines,
                trace = trace,
                axis = axis,
                time = time,
                figure = figure,
                missing = missing,
                onStop = onStop
            )
        }
        projects.groupBy { it.group }.forEach { (group, items) ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(group, style = MaterialTheme.typography.titleMedium, color = c.inkSecondary)
                items.forEach { project ->
                    val active = project.id == selectedId
                    Text(
                        text = project.title,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lab_project_${project.id}")
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPlay(project.id) }
                            .background(if (active) c.sagittalTeal else c.surfacePanel)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        color = if (active) c.onAccent else c.inkPrimary,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun InstrumentPanel(
    title: String,
    lines: List<Pair<String, String>>,
    trace: List<Float>,
    axis: LabAxisScale,
    time: LabTimeScale,
    figure: LabFigure,
    missing: String?,
    onStop: () -> Unit
) {
    val c = KineticTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.surfacePanel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(c.sagittalTeal)
            )
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.inkPrimary, modifier = Modifier.weight(1f))
            Text(
                "Stop",
                modifier = Modifier
                    .testTag("lab_stop")
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onStop)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                color = c.sagittalTeal,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (missing != null) {
            Text(missing, color = c.inkSecondary, modifier = Modifier.testTag("lab_missing"))
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                FrameMark(figure)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${axis.name} (${axis.unit})",
                        color = c.inkSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("lab_axis")
                    )
                    Row(verticalAlignment = Alignment.Top) {
                        Trace(trace, axis, Modifier.weight(1f))
                        TickScale(axis, trace.lastOrNull())
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(time.oldest, color = c.inkSecondary, style = TabularTelemetryStyle, modifier = Modifier.testTag("lab_time_oldest"))
                        Text(time.newest, color = c.inkPrimary, style = TabularTelemetryStyle, modifier = Modifier.testTag("lab_time_now"))
                    }
                }
            }
            lines.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, value) ->
                        val index = lines.indexOf(label to value)
                        Column(Modifier.weight(1f).testTag("lab_value_$index")) {
                            Text(
                                label,
                                color = when (label) {
                                    "x" -> c.sagittalTeal
                                    "y" -> c.contralateralAmber
                                    else -> c.inkSecondary
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                value.substringBefore(' '),
                                color = c.inkPrimary,
                                style = TabularTelemetryStyle.copy(fontSize = 28.sp, lineHeight = 32.sp)
                            )
                            Text(
                                value.substringAfter(' ', ""),
                                color = c.inkSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FrameMark(figure: LabFigure) {
    val c = KineticTheme.colors
    if (figure.kind == LabFigureKind.Scalar) {
        Column(Modifier.width(88.dp).testTag("lab_frame")) {
            Text(figure.quantityName, color = c.inkPrimary, style = MaterialTheme.typography.bodyMedium)
            Text(figure.unit, color = c.inkSecondary, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(96.dp).testTag("lab_frame")) {
            val ox = size.width / 2f
            val oy = size.height / 2f
            val reach = size.minDimension * 0.36f
            fun tip(right: Float, up: Float) = Offset(ox + right * reach, oy - up * reach)
            fun DrawScope.arrow(color: Color, to: Offset, width: Float) {
                val from = Offset(ox, oy)
                drawLine(color, from, to, strokeWidth = width, cap = StrokeCap.Round)
                val dx = to.x - from.x
                val dy = to.y - from.y
                val len = kotlin.math.sqrt(dx * dx + dy * dy)
                if (len < 1f) return
                val ux = dx / len
                val uy = dy / len
                val head = 8.dp.toPx()
                val wing = 3.5.dp.toPx()
                val base = Offset(to.x - ux * head, to.y - uy * head)
                val path = Path().apply {
                    moveTo(to.x, to.y)
                    lineTo(base.x - uy * wing, base.y + ux * wing)
                    lineTo(base.x + uy * wing, base.y - ux * wing)
                    close()
                }
                drawPath(path, color)
            }
            arrow(c.sagittalTeal, tip(figure.xAxis.right, figure.xAxis.up), 3.dp.toPx())
            arrow(c.contralateralAmber, tip(figure.yAxis.right, figure.yAxis.up), 3.dp.toPx())
            if (figure.kind == LabFigureKind.Triad || figure.kind == LabFigureKind.Inclination) {
                val vx = figure.vectorRight
                val vy = figure.vectorUp
                val vz = figure.vectorOut
                val mag = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(0.001f)
                val inPlane = kotlin.math.sqrt(vx * vx + vy * vy) / mag
                if (inPlane > 0.04f) {
                    arrow(c.inkPrimary, tip(vx / mag, vy / mag), 2.dp.toPx())
                }
                val zFrac = kotlin.math.abs(vz) / mag
                if (zFrac > 0.12f) {
                    val radius = 5.dp.toPx() + reach * 0.30f * zFrac
                    drawCircle(
                        color = c.inkPrimary,
                        radius = radius,
                        center = Offset(ox, oy),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                    if (vz < 0f) {
                        val d = radius * 0.55f
                        drawLine(c.inkPrimary, Offset(ox - d, oy - d), Offset(ox + d, oy + d), strokeWidth = 1.5.dp.toPx())
                        drawLine(c.inkPrimary, Offset(ox + d, oy - d), Offset(ox - d, oy + d), strokeWidth = 1.5.dp.toPx())
                    }
                }
            }
            drawCircle(c.inkPrimary, radius = 3.5.dp.toPx(), center = Offset(ox, oy))
        }
        val caption = when (figure.kind) {
            LabFigureKind.Inclination -> "pitch ${"%.0f".format(figure.pitchDeg)}°  roll ${"%.0f".format(figure.rollDeg)}°"
            LabFigureKind.Attitude -> "yaw ${"%.0f".format(figure.yawDeg)}°  pitch ${"%.0f".format(figure.pitchDeg)}°  roll ${"%.0f".format(figure.rollDeg)}°"
            else -> "Teal is +x. Amber is +y. A ring is +z out of the screen."
        }
        Text(
            caption,
            color = c.inkSecondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.widthIn(max = 210.dp).testTag("lab_frame_caption")
        )
    }
}

private val PlotHeight = 120.dp

@Composable
private fun TickScale(axis: LabAxisScale, current: Float?) {
    val c = KineticTheme.colors
    val density = LocalDensity.current
    val labelHeight = 14.dp
    val laneWidth = 52.dp
    val places = with(density) {
        labTickPlaces(axis.ticks, axis.low, axis.high, PlotHeight.toPx(), labelHeight.toPx())
    }
    val lanes = (places.maxOfOrNull { it.lane } ?: 0) + 1
    Box(Modifier.height(PlotHeight).width(laneWidth * lanes)) {
        axis.ticks.forEachIndexed { index, tick ->
            val place = places.getOrNull(index) ?: return@forEachIndexed
            val live = current != null && tick == current
            Text(
                labTickLabel(tick, axis.high - axis.low),
                color = if (live) c.inkPrimary else c.inkSecondary,
                style = TabularTelemetryStyle.copy(fontSize = 11.sp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = laneWidth * place.lane, y = with(density) { place.top.toDp() })
                    .testTag("lab_tick_$index")
            )
        }
    }
}

@Composable
private fun Trace(samples: List<Float>, axis: LabAxisScale, modifier: Modifier = Modifier) {
    val c = KineticTheme.colors
    Canvas(modifier.height(PlotHeight).testTag("lab_trace")) {
        val low = axis.low
        val high = axis.high
        val span = (high - low).coerceAtLeast(0.05f)
        drawLine(
            c.inkSecondary.copy(alpha = 0.35f),
            Offset(size.width, 0f),
            Offset(size.width, size.height),
            strokeWidth = 1.dp.toPx()
        )
        axis.ticks.forEach { tick ->
            val y = size.height - ((tick - low) / span) * size.height
            drawLine(
                c.inkSecondary.copy(alpha = 0.55f),
                Offset(size.width - 5.dp.toPx(), y),
                Offset(size.width, y),
                strokeWidth = 1.dp.toPx()
            )
        }
        if (samples.size < 2) return@Canvas
        val path = Path()
        samples.forEachIndexed { index, sample ->
            val x = index / samples.lastIndex.toFloat() * size.width
            val y = size.height - ((sample - low) / span) * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = c.sagittalTeal, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}
