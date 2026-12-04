package com.kineticcap.mocap

import androidx.test.platform.app.InstrumentationRegistry
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.data.SessionRepository
import com.kineticcap.mocap.export.ArmatureExportConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Writes the three armature files the Blender gate pulls from the tablet.
 */
class ArmatureDeviceExportInstrumentationTest {

    @Test
    fun exportsGlbBvhAndRigJsonAtConfirmedHeight() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = SessionRepository(context)
        val session = repo.listSessions().firstNotNullOf { header ->
            repo.loadSession(header.id)?.takeIf { it.frames.isNotEmpty() }
        }
        val config = ArmatureExportConfig(subjectHeightCm = 182f)
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val names = listOf(
            ExportFormat.GLB to "armature_device.glb",
            ExportFormat.BVH to "armature_device.bvh",
            ExportFormat.RIG_JSON to "armature_device.rig.json"
        )
        for ((format, name) in names) {
            val written = repo.exportSessionToFile(session, format, armatureConfig = config)
            val parked = File(dir, name)
            written.copyTo(parked, overwrite = true)
            assertTrue("$name is empty", parked.length() > 256L)
        }
        val glb = File(dir, "armature_device.glb").readBytes()
        assertEquals(0x67, glb[0].toInt() and 0xFF)
        assertEquals(0x6C, glb[1].toInt() and 0xFF)
        assertEquals(0x54, glb[2].toInt() and 0xFF)
        assertEquals(0x46, glb[3].toInt() and 0xFF)
        val bvh = File(dir, "armature_device.bvh").readText()
        assertTrue(bvh.contains("ROOT Hips"))
        assertTrue(File(dir, "armature_device.rig.json").readText().contains("kineticcap.armature.v1"))
    }
}
