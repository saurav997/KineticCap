package com.kineticcap.mocap.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.lab.LabCatalog
import com.kineticcap.mocap.lab.LabProject
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.QuietTitleStyle
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle

@Composable
fun LabScreen(
    projects: List<LabProject>,
    selectedId: String?,
    lines: List<Pair<String, String>>,
    trace: List<Float>,
    missing: String?,
    onPlay: (String) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val selected = selectedId?.let { LabCatalog.byId(it) }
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
            InstrumentPanel(
                title = selected.title,
                lines = lines,
                trace = trace,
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
        Trace(trace)
        if (missing != null) {
            Text(missing, color = c.inkSecondary, modifier = Modifier.testTag("lab_missing"))
        } else {
            lines.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, value) ->
                        val index = lines.indexOf(label to value)
                        Column(Modifier.weight(1f).testTag("lab_value_$index")) {
                            Text(label, color = c.inkSecondary, style = MaterialTheme.typography.bodySmall)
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
private fun Trace(samples: List<Float>) {
    val c = KineticTheme.colors
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
    ) {
        if (samples.size < 2) return@Canvas
        val min = samples.min()
        val span = (samples.max() - min).coerceAtLeast(0.05f)
        val path = Path()
        samples.forEachIndexed { index, sample ->
            val x = index / (samples.lastIndex).toFloat() * size.width
            val y = size.height - ((sample - min) / span) * (size.height - 4.dp.toPx()) - 2.dp.toPx()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path,
            color = c.sagittalTeal,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}
