package com.kineticcap.mocap

import com.kineticcap.mocap.ui.UiDestination
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialCatalogTest {

    @Test
    fun everyScreenHasAGuideStepAndIdsAreUnique() {
        val ids = TutorialCatalog.steps.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(UiDestination.entries.toSet(), TutorialCatalog.steps.map { it.opens }.toSet())
        assertTrue(TutorialCatalog.revision >= 1)
    }

    @Test
    fun copyIsShortAndSentenceCase() {
        TutorialCatalog.steps.forEach { step ->
            assertTrue(step.title.isNotBlank())
            assertTrue(step.title != step.title.uppercase())
            assertTrue(step.body.endsWith("."))
            assertTrue(step.body.length < 180)
            assertTrue(!step.title.contains("—"))
        }
    }
}
