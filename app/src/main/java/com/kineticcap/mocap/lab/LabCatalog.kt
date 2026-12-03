package com.kineticcap.mocap.lab

import android.hardware.Sensor

enum class LabInput(val sensorType: Int, val unit: String) {
    ACCELEROMETER(Sensor.TYPE_ACCELEROMETER, "m/s²"),
    LINEAR_ACCELERATION(Sensor.TYPE_LINEAR_ACCELERATION, "m/s²"),
    GYROSCOPE(Sensor.TYPE_GYROSCOPE, "rad/s"),
    MAGNETIC_FIELD(Sensor.TYPE_MAGNETIC_FIELD, "µT"),
    PRESSURE(Sensor.TYPE_PRESSURE, "hPa"),
    LIGHT(Sensor.TYPE_LIGHT, "lx"),
    PROXIMITY(Sensor.TYPE_PROXIMITY, "cm"),
    GRAVITY(Sensor.TYPE_GRAVITY, "m/s²"),
    ATTITUDE(Sensor.TYPE_ROTATION_VECTOR, "°")
}

data class LabProject(
    val id: String,
    val title: String,
    val group: String,
    val input: LabInput,
    val rateHz: Int = 50,
    val builtIn: Boolean = true
)

object LabCatalog {
    val builtIn: List<LabProject> = listOf(
        LabProject("acc_g", "Acceleration with g", "Raw sensors", LabInput.ACCELEROMETER),
        LabProject("acc_lin", "Acceleration without g", "Raw sensors", LabInput.LINEAR_ACCELERATION),
        LabProject("gyro", "Gyroscope", "Raw sensors", LabInput.GYROSCOPE),
        LabProject("mag", "Magnetometer", "Raw sensors", LabInput.MAGNETIC_FIELD),
        LabProject("pressure", "Pressure", "Raw sensors", LabInput.PRESSURE, rateHz = 10),
        LabProject("light", "Light", "Raw sensors", LabInput.LIGHT, rateHz = 5),
        LabProject("proximity", "Proximity", "Raw sensors", LabInput.PROXIMITY, rateHz = 5),
        LabProject("inclination", "Inclination", "Mechanics", LabInput.GRAVITY, rateHz = 25),
        LabProject("attitude", "Attitude", "Mechanics", LabInput.ATTITUDE, rateHz = 25)
    )

    fun byId(id: String, custom: List<LabProject> = emptyList()): LabProject? =
        (builtIn + custom).firstOrNull { it.id == id }
}
