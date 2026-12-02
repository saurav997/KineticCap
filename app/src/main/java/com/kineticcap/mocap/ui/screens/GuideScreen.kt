package com.kineticcap.mocap.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kineticcap.mocap.ui.UiDestination
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.QuietTitleStyle

@Composable
fun GuideScreen(
    onOpen: (UiDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(UiDestination.GUIDE.screenTag)
            .background(KineticPalette.ObsidianSlate)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text(
            text = "How to record",
            style = MaterialTheme.typography.headlineSmall,
            color = KineticPalette.CalibrationChalk
        )
        Text(
            text = "Nothing here changes your recording until you ask it to.",
            style = MaterialTheme.typography.bodyMedium,
            color = KineticPalette.MutedSteel
        )
        TutorialCatalog.steps.forEachIndexed { index, step ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guide_step_${step.id}")
                    .background(KineticPalette.GoniometerPanel, RoundedCornerShape(22.dp))
                    .clickable { onOpen(step.opens) }
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "${index + 1}",
                        style = QuietTitleStyle,
                        color = KineticPalette.CalibrationChalk
                    )
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = KineticPalette.CalibrationChalk
                    )
                }
                Text(
                    text = step.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KineticPalette.MutedSteel
                )
                Text(
                    text = "Open ${step.opens.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KineticPalette.SagittalTeal
                )
            }
        }
    }
}
