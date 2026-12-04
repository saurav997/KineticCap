package com.kineticcap.mocap.data

import kotlinx.serialization.json.Json

/** The two JSON dialects the app writes. Every encoder and decoder uses one of these. */
object AppJson {
    /**
     * Files that stay on this phone. A two-phone trial stores a point the solver rejected as NaN,
     * so on-device files must round-trip non-finite floats.
     */
    val storage: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        allowSpecialFloatingPointValues = true
    }

    /** Payloads that leave the phone (Firestore, exports). Strict JSON only. */
    val wire: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
}
