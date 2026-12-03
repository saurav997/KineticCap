package com.kineticcap.mocap

import com.kineticcap.mocap.multiview.MultiviewLinearAlgebra
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs

class SvdCrossTest {
    @Test
    fun theThirdAxisIsTheCrossProductOfTheFirstTwo() {
        val matrix = doubleArrayOf(
            2.0, 0.0, 0.0,
            0.0, 3.0, 0.0,
            0.0, 0.0, 4.0
        )
        val (u, _) = MultiviewLinearAlgebra.svd3x3Proper(matrix)
        val u0 = doubleArrayOf(u[0], u[3], u[6])
        val u1 = doubleArrayOf(u[1], u[4], u[7])
        val u2 = doubleArrayOf(u[2], u[5], u[8])
        val cross = doubleArrayOf(
            u0[1] * u1[2] - u0[2] * u1[1],
            u0[2] * u1[0] - u0[0] * u1[2],
            u0[0] * u1[1] - u0[1] * u1[0]
        )
        for (index in 0 until 3) {
            assertEquals(cross[index], u2[index], 1e-8)
        }
        val det = u[0] * (u[4] * u[8] - u[5] * u[7]) -
            u[1] * (u[3] * u[8] - u[5] * u[6]) +
            u[2] * (u[3] * u[7] - u[4] * u[6])
        assertEquals(1.0, abs(det), 1e-8)
    }
}
