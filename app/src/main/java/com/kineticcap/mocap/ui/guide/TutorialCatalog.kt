package com.kineticcap.mocap.ui.guide

import com.kineticcap.mocap.ui.UiDestination

/**
 * The in-app guide. Add a step here whenever a feature ships.
 * The `update-tutorial` workflow is the only supported way to extend this list
 * after a feature lands, so the guide cannot lag behind the product.
 */
data class TutorialStep(
    val id: String,
    val title: String,
    val body: String,
    val opens: UiDestination
)

object TutorialCatalog {
    const val revision: Int = 3

    val steps: List<TutorialStep> = listOf(
        TutorialStep(
            id = "record",
            title = "Record a movement",
            body = "Stand far enough back that your head and feet stay in frame. Tap Record, move, then tap Save.",
            opens = UiDestination.RECORD
        ),
        TutorialStep(
            id = "setup",
            title = "Set your height",
            body = "Enter height and mass, hold still, and capture a relaxed stance. Angles then start near zero.",
            opens = UiDestination.SETUP
        ),
        TutorialStep(
            id = "sessions",
            title = "Look back at a session",
            body = "Open a saved session, drag through the movement, and export a file when you want it on a computer.",
            opens = UiDestination.SESSIONS
        ),
        TutorialStep(
            id = "model",
            title = "Stay with the smooth model",
            body = "Lite is the default because it keeps up. Change the model on Record only if the skeleton slips.",
            opens = UiDestination.RECORD
        ),
        TutorialStep(
            id = "heat",
            title = "Let the phone cool itself",
            body = "Settings slows the camera when the phone gets hot. Leave the computer address empty unless you are sending a session to a desktop.",
            opens = UiDestination.SETTINGS
        ),
        TutorialStep(
            id = "zoom",
            title = "Widen the frame",
            body = "Pinch the picture, or slide from Wide toward a closer view. Both cameras open at the widest view they can make.",
            opens = UiDestination.RECORD
        ),
        TutorialStep(
            id = "signin",
            title = "Create an account",
            body = "Open Settings and sign in with email and a password, or create an account if this is your first phone.",
            opens = UiDestination.SETTINGS
        ),
        TutorialStep(
            id = "offline",
            title = "Keep recording offline",
            body = "The app works offline. A session you save with no network stays on this phone until it can sync.",
            opens = UiDestination.RECORD
        ),
        TutorialStep(
            id = "multidevice",
            title = "Open your other device",
            body = "After sync, another device signed into the same account sees the sessions.",
            opens = UiDestination.SESSIONS
        ),
        TutorialStep(
            id = "guide",
            title = "This guide grows with the app",
            body = "Each new feature adds a step here. Open Guide again any time you forget a gesture.",
            opens = UiDestination.GUIDE
        )
    )
}
