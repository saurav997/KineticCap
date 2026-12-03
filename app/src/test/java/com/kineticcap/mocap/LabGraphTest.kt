package com.kineticcap.mocap

import com.kineticcap.mocap.lab.LabCatalog
import com.kineticcap.mocap.lab.LabFigureKind
import com.kineticcap.mocap.lab.LabMath
import com.kineticcap.mocap.lab.LabTurn
import com.kineticcap.mocap.lab.labFigure
import com.kineticcap.mocap.lab.labTickLabel
import com.kineticcap.mocap.lab.labTickPlaces
import com.kineticcap.mocap.lab.labTimeScale
import com.kineticcap.mocap.lab.labTurn
import com.kineticcap.mocap.lab.labYAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LabGraphTest {
    @Test
    fun everyBuiltInScaleNamesThePlottedQuantityAndHoldsMinMaxAndCurrent() {
        val samples = listOf(1f, 4f, 2.5f)
        val named = mapOf(
            "acc_g" to ("Absolute acceleration" to "m/s²"),
            "acc_lin" to ("Absolute acceleration" to "m/s²"),
            "gyro" to ("Absolute rotation" to "rad/s"),
            "mag" to ("Absolute magnetic field" to "µT"),
            "pressure" to ("Pressure" to "hPa"),
            "light" to ("Illuminance" to "lx"),
            "proximity" to ("Proximity" to "cm"),
            "inclination" to ("Pitch" to "°"),
            "attitude" to ("Yaw" to "°")
        )
        assertEquals(named.keys, LabCatalog.builtIn.map { it.id }.toSet())
        LabCatalog.builtIn.forEach { project ->
            val axis = labYAxis(project.id, samples)
            val (name, unit) = named.getValue(project.id)
            assertEquals(project.id, name, axis.name)
            assertEquals(project.id, unit, axis.unit)
            assertTrue(axis.ticks.contains(samples.min()))
            assertTrue(axis.ticks.contains(samples.max()))
            assertTrue(axis.ticks.contains(samples.last()))
            assertTrue(axis.ticks.first() <= samples.min())
            assertTrue(axis.ticks.last() >= samples.max())
            assertTrue(axis.low < samples.min())
            assertTrue(axis.high > samples.max())
            val figure = labFigure(project.id, 0f, 0f, 9.81f, 1f, LabTurn.Natural)
            assertEquals(axis.name, figure.quantityName)
            assertEquals(axis.unit, figure.unit)
        }
        assertTrue(labYAxis("acc_g", emptyList()).ticks.isEmpty())
        assertEquals("9.825", labTickLabel(9.825f, span = 0.04f))
        assertEquals("4.00", labTickLabel(4f, span = 1.2f))
        assertEquals("−2.50", labTickLabel(-2.5f, span = 5f))
    }

    @Test
    fun tickPlacesPutTheHighValueAboveTheLowValue() {
        val ticks = listOf(9.76f, 9.82f, 9.86f)
        val places = labTickPlaces(ticks, low = 9.70f, high = 9.92f, height = 160f, labelHeight = 16f)
        assertEquals(ticks.size, places.size)
        assertTrue(places.last().top < places[1].top)
        assertTrue(places[1].top < places.first().top)
        places.forEach { place ->
            assertTrue(place.top >= 0f)
            assertTrue(place.top <= 160f - 16f)
        }
        val crowded = labTickPlaces(listOf(0f, 0.02f, 1f), low = 0f, high = 1f, height = 100f, labelHeight = 20f)
        assertTrue(crowded.first().lane != crowded[1].lane)
        assertTrue(crowded.last().top < crowded.first().top)
        assertTrue(labTickPlaces(emptyList(), 0f, 1f, 100f, 16f).isEmpty())
    }

    @Test
    fun timeLabelsPutNowAtZeroAndSpanTheBuffer() {
        val time = labTimeScale(sampleCount = 50, rateHz = 50)
        assertEquals(49f / 50f, time.spanSeconds, 0.0001f)
        assertEquals("0", time.newest)
        assertEquals("−0.98s", time.oldest)
        assertEquals("0", labTimeScale(1, 25).oldest)
        assertEquals("0", labTimeScale(0, 50).oldest)
        LabCatalog.builtIn.forEach { project ->
            val count = 16
            val timeForProject = labTimeScale(count, project.rateHz)
            assertEquals(project.id, (count - 1f) / project.rateHz, timeForProject.spanSeconds, 0.0001f)
            assertEquals("0", timeForProject.newest)
            assertTrue(project.id, timeForProject.oldest.startsWith("−") && timeForProject.oldest.endsWith("s"))
            assertTrue(project.id, !timeForProject.oldest.contains("1970") && !timeForProject.oldest.contains("-"))
        }
        assertEquals(10, LabCatalog.byId("pressure")!!.rateHz)
        assertEquals("−1.00s", labTimeScale(11, LabCatalog.byId("pressure")!!.rateHz).oldest)
        assertEquals(5, LabCatalog.byId("light")!!.rateHz)
        assertEquals("−4.80s", labTimeScale(25, LabCatalog.byId("light")!!.rateHz).oldest)
        assertEquals(25, LabCatalog.byId("inclination")!!.rateHz)
        assertEquals("−0.96s", labTimeScale(25, LabCatalog.byId("attitude")!!.rateHz).oldest)
    }

    @Test
    fun vectorAxesStayOnTheHardwareFrameWhenTheDisplayTurns() {
        listOf("acc_g", "acc_lin", "gyro", "mag").forEach { id ->
            val natural = labFigure(id, 1f, 0f, 9f, 1f, LabTurn.Natural)
            assertEquals(LabFigureKind.Triad, natural.kind)
            assertTrue(natural.xAxis.right > 0.9f)
            assertEquals(0f, natural.xAxis.up, 0.01f)
            assertTrue(natural.yAxis.up > 0.9f)
            val quarter = labFigure(id, 1f, 0f, 9f, 1f, LabTurn.Quarter)
            assertTrue(quarter.xAxis.up > 0.9f)
            assertEquals(0f, quarter.xAxis.right, 0.01f)
            assertTrue(quarter.yAxis.right < -0.9f)
            assertEquals(0f, quarter.yAxis.up, 0.01f)
            val threeQuarter = labFigure(id, 1f, 0f, 9f, 1f, LabTurn.ThreeQuarter)
            assertTrue(threeQuarter.xAxis.up < -0.9f)
            assertEquals(0f, threeQuarter.xAxis.right, 0.01f)
            assertTrue(threeQuarter.yAxis.right > 0.9f)
            assertEquals(0f, threeQuarter.yAxis.up, 0.01f)
        }
        assertEquals(LabTurn.Natural, labTurn(0))
        assertEquals(LabTurn.Quarter, labTurn(1))
        assertEquals(LabTurn.Half, labTurn(2))
        assertEquals(LabTurn.ThreeQuarter, labTurn(3))
    }

    @Test
    fun inclinationAndAttitudeFiguresReuseTheReadoutMath() {
        val level = LabMath.inclinationDegrees(0f, 0f, 9.81f)
        val levelFigure = labFigure("inclination", 0f, 0f, 9.81f, 1f, LabTurn.Natural)
        assertEquals(LabFigureKind.Inclination, levelFigure.kind)
        assertEquals(level.first, levelFigure.pitchDeg, 0.001f)
        assertEquals(level.second, levelFigure.rollDeg, 0.001f)

        val tilted = LabMath.inclinationDegrees(9.81f, 0f, 0f)
        val tiltedFigure = labFigure("inclination", 9.81f, 0f, 0f, 1f, LabTurn.Half)
        assertEquals(tilted.first, tiltedFigure.pitchDeg, 0.01f)
        assertEquals(tilted.second, tiltedFigure.rollDeg, 0.01f)
        assertTrue(tiltedFigure.xAxis.right < -0.9f)

        val flat = labFigure("attitude", 0f, 0f, 0f, 1f, LabTurn.Natural)
        val flatAngles = LabMath.attitudeDegrees(0f, 0f, 0f, 1f)
        assertEquals(LabFigureKind.Attitude, flat.kind)
        assertEquals(flatAngles.first, flat.yawDeg, 0.01f)
        assertEquals(flatAngles.second, flat.pitchDeg, 0.01f)
        assertEquals(flatAngles.third, flat.rollDeg, 0.01f)

        val yawed = labFigure("attitude", 0f, 0f, 0.70710678f, 0.70710678f, LabTurn.Quarter)
        val yawedAngles = LabMath.attitudeDegrees(0f, 0f, 0.70710678f, 0.70710678f)
        assertEquals(yawedAngles.first, yawed.yawDeg, 0.05f)
        assertEquals(yawedAngles.second, yawed.pitchDeg, 0.05f)
        assertEquals(yawedAngles.third, yawed.rollDeg, 0.05f)
        assertTrue(abs(yawed.yawDeg) > 80f)
    }

    @Test
    fun pressureLightAndProximityDoNotDrawATriad() {
        listOf("pressure" to "hPa", "light" to "lx", "proximity" to "cm").forEach { (id, unit) ->
            val figure = labFigure(id, 1000f, 0f, 0f, 1f, LabTurn.Natural)
            assertEquals(LabFigureKind.Scalar, figure.kind)
            assertEquals(unit, figure.unit)
            assertTrue(figure.quantityName.isNotBlank())
            val turned = labFigure(id, 1000f, 0f, 0f, 1f, LabTurn.Half)
            assertEquals(LabFigureKind.Scalar, turned.kind)
            assertEquals(figure.quantityName, turned.quantityName)
        }
    }
}
