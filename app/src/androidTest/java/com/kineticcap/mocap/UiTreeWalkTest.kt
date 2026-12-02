package com.kineticcap.mocap

import android.Manifest
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.rule.GrantPermissionRule
import com.kineticcap.mocap.ui.UiDestination
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

/**
 * Walks every destination the way a person would: open, then each tab.
 * The guide catalog is what makes a new screen show up in this list.
 */
class UiTreeWalkTest {

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.CAMERA))
        .around(composeRule)

    @Test
    fun everyDestinationShowsItsOwnScreen() {
        composeRule.waitUntil(8_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(UiDestination.GUIDE.navTag), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        UiDestination.entries.forEach { destination ->
            composeRule.onNodeWithTag(destination.navTag).performClick()
            composeRule.onNodeWithTag(destination.screenTag).assertExists()
        }
    }
}
