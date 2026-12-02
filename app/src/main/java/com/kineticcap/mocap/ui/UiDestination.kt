package com.kineticcap.mocap.ui

/**
 * Every place a person can land in the app. The guide, the navigation, and the
 * instrumented walk all read this list so a new screen cannot ship without a stop on the tour.
 */
enum class UiDestination(
    val label: String,
    val navTag: String,
    val screenTag: String
) {
    RECORD("Record", "nav_Record", "screen_Record"),
    SETUP("Setup", "nav_Setup", "screen_Setup"),
    SESSIONS("Sessions", "nav_Sessions", "screen_Sessions"),
    GUIDE("Guide", "nav_Guide", "screen_Guide"),
    SETTINGS("Settings", "nav_Settings", "screen_Settings")
}
