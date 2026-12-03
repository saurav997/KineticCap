package com.kineticcap.mocap.ui.guide

import com.kineticcap.mocap.ui.UiDestination

/**
 * Interactive OpenCap-style step-by-step tutorial walkthrough catalog.
 * Drives the live screen tour on first launch and whenever Tutorial mode is enabled in Settings.
 */
data class TutorialStep(
    val id: String,
    val title: String,
    val body: String,
    val actionHint: String,
    val opens: UiDestination,
    val prefersTwoPhoneMode: Boolean = false
)

object TutorialCatalog {
    const val revision: Int = 9

    val steps: List<TutorialStep> = listOf(
        TutorialStep(
            id = "setup_rig",
            title = "Position phones and enter height",
            body = "Enter exact height and mass, then place each phone 2.5 to 3.5 m away at waist height so head and feet stay inside the frame.",
            actionHint = "For two-phone 3D capture, set tripods 30° to 45° apart facing the movement zone.",
            opens = UiDestination.SETUP
        ),
        TutorialStep(
            id = "neutral_pose",
            title = "Capture a motionless neutral stance",
            body = "Stand upright and relaxed for 3 seconds while tapping Capture neutral pose so joint angles zero cleanly and segment lengths scale.",
            actionHint = "Do not move or tilt the tripod after calibration; a 5° IMU guard checks rig stability.",
            opens = UiDestination.SETUP
        ),
        TutorialStep(
            id = "pair_qr",
            title = "Pair two phones with one QR code",
            body = "Switch Record to Two phones on the same Wi-Fi, tap Start as hub on phone A, and scan the trial QR code from phone B.",
            actionHint = "Both rear cameras lock to their widest view automatically so focal length stays constant.",
            opens = UiDestination.RECORD,
            prefersTwoPhoneMode = true
        ),
        TutorialStep(
            id = "arm_raise_sync",
            title = "Sync cameras with one arm raise",
            body = "Tap Record on both phones, face the hub, and raise both arms briskly once before your movement so sub-frame velocity sync locks.",
            actionHint = "A 3-second pre-roll buffer keeps early arm raises, and tapping Save on either phone stops both.",
            opens = UiDestination.RECORD,
            prefersTwoPhoneMode = true
        ),
        TutorialStep(
            id = "single_zoom",
            title = "Frame single-phone capture cleanly",
            body = "In Single phone mode both cameras open at their widest view, and you can pinch or slide from Wide when framing smaller rooms.",
            actionHint = "MediaPipe Lite runs fastest for real-time feedback; switch models anytime in the top strip.",
            opens = UiDestination.RECORD
        ),
        TutorialStep(
            id = "export_armature",
            title = "Export a Blender armature",
            body = "In Sessions, confirm the subject height and export a glTF armature, a BVH file, or a rig JSON.",
            actionHint = "The glTF file stores quaternions so the shoulder does not lock.",
            opens = UiDestination.SESSIONS
        ),
        TutorialStep(
            id = "sessions_3d",
            title = "Review 3D kinematics and export",
            body = "After Save, the hub triangulates a Two-phone DLT 3D skeleton in Sessions ready for waveform scrubbing and OpenSim TRC or MOT export.",
            actionHint = "After sync, another device signed into the same account sees the sessions.",
            opens = UiDestination.SESSIONS
        ),
        TutorialStep(
            id = "lab_sensors",
            title = "Measure with the Lab",
            body = "Open Lab and play Acceleration with g. The x, y, and z values use the same units as a phone physics lab.",
            actionHint = "Lab stops when you return to Record so the pose camera is not running as well.",
            opens = UiDestination.LAB
        ),
        TutorialStep(
            id = "lab_attitude",
            title = "Read the phone attitude",
            body = "In Lab, play Attitude. Yaw, pitch, and roll show which way the phone is facing, in degrees.",
            actionHint = "Yaw uses the rotation sensor and can drift. Inclination is pitch and roll from gravity only.",
            opens = UiDestination.LAB
        ),
        TutorialStep(
            id = "account_offline",
            title = "Sign in and keep recording offline",
            body = "Open Settings to sign in with email, continue with Google, or switch Daylight lab and Night studio themes. The app works offline and syncs later.",
            actionHint = "Toggle Tutorial mode in Settings anytime to keep setup checklists visible or replay this tour.",
            opens = UiDestination.SETTINGS
        )
    )
}
