package com.kineticcap.mocap.ui

/**
 * Core studio destinations. Contextual OpenCap setup & multi-device sync guidance
 * now lives directly over these screens via the interactive tutorial overlay.
 */
enum class UiDestination(
    val label: String,
    val navTag: String,
    val screenTag: String
) {
    RECORD("Record", "nav_Record", "screen_Record"),
    SETUP("Setup", "nav_Setup", "screen_Setup"),
    SESSIONS("Sessions", "nav_Sessions", "screen_Sessions"),
    LAB("Lab", "nav_Lab", "screen_Lab"),
    SETTINGS("Settings", "nav_Settings", "screen_Settings")
}
