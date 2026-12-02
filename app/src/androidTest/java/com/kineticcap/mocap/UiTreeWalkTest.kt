package com.kineticcap.mocap

import android.Manifest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.rule.GrantPermissionRule
import com.kineticcap.mocap.ui.UiDestination
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/**
 * Walks all four studio destinations, verifies the interactive tutorial overlay,
 * checks Two-phone 3D rig mode on Record, and switches Daylight lab / Night studio themes.
 */
class UiTreeWalkTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.CAMERA))
        .around(composeRule)

    @Test
    fun everyDestinationTutorialOverlayTwoPhoneRigAndThemesWorkOnDevice() {
        composeRule.waitUntil(8_000) {
            composeRule.onAllNodes(hasTestTag(UiDestination.RECORD.navTag), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        // If first-launch tutorial overlay is open, step once and close cleanly
        if (composeRule.onAllNodes(hasTestTag("tutorial_overlay"), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        ) {
            composeRule.onNodeWithTag("tutorial_next").performClick()
            composeRule.onNodeWithTag("tutorial_skip").performClick()
        }

        // Walk all 4 destinations (Record, Setup, Sessions, Settings)
        UiDestination.entries.forEach { destination ->
            composeRule.onNodeWithTag(destination.navTag).performClick()
            composeRule.onNodeWithTag(destination.screenTag).assertExists()
        }

        // Switch appearance in Settings to Daylight lab (Light mode) and launch tutorial tour
        composeRule.onNodeWithTag("theme_LIGHT").performClick()
        composeRule.onNodeWithTag("btn_launch_walkthrough").performClick()
        composeRule.onNodeWithTag("tutorial_overlay").assertExists()
        composeRule.onNodeWithTag("tutorial_skip").performClick()

        // Switch Record into Two-phone 3D mode and verify QR pairing controls render
        composeRule.onNodeWithTag(UiDestination.RECORD.navTag).performClick()
        composeRule.onNodeWithTag("rig_mode_TWO_PHONES").performClick()
        composeRule.onNodeWithTag("two_phone_card").assertExists()
        composeRule.onNodeWithTag("rig_mode_SINGLE_PHONE").performClick()
    }
}
