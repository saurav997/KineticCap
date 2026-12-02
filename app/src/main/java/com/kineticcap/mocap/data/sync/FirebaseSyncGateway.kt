package com.kineticcap.mocap.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class CloudSnapshot(
    val sessionPayloads: List<String> = emptyList(),
    val settingsPayload: String? = null
)

class CloudListenHandle(private val registrations: List<ListenerRegistration>) {
    fun stop() {
        registrations.forEach { registration ->
            runCatching { registration.remove() }
        }
    }
}

/**
 * Email/password accounts and the user's Firestore folder.
 * When google-services.json was not baked into the build, [configured] is false
 * and nothing here starts the camera or a pose model.
 */
class FirebaseSyncGateway(private val context: Context) {
    fun configured(): Boolean {
        val id = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        if (id == 0) return false
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context) != null
            } else {
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun online(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun uid(): String? = authOrNull()?.currentUser?.uid

    fun email(): String? = authOrNull()?.currentUser?.email

    suspend fun createAccount(email: String, password: String): Result<Unit> =
        authCall { it.createUserWithEmailAndPassword(email, password) }

    suspend fun signIn(email: String, password: String): Result<Unit> =
        authCall { it.signInWithEmailAndPassword(email, password) }

    fun signOut() {
        authOrNull()?.signOut()
    }

    fun push(uid: String, entry: OutboxEntry, onDone: (Boolean) -> Unit) {
        val db = firestoreOrNull()
        if (db == null || !configured()) {
            onDone(false)
            return
        }
        val doc = when (entry.kind) {
            OutboxDrainer.KIND_SESSION -> db.collection("users").document(uid).collection("sessions").document(entry.entityId)
            OutboxDrainer.KIND_SETTINGS -> db.collection("users").document(uid).collection("settings").document("pipeline")
            else -> {
                onDone(false)
                return
            }
        }
        doc.set(mapOf("payload" to entry.payloadJson, "updatedAtEpochMs" to entry.enqueuedAtEpochMs))
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { onDone(false) }
    }

    suspend fun pull(uid: String): CloudSnapshot {
        val db = firestoreOrNull() ?: return CloudSnapshot()
        if (uid.isBlank()) return CloudSnapshot()
        val sessionSnap = db.collection("users").document(uid).collection("sessions").get().awaitOrNull()
        val settingsSnap = db.collection("users").document(uid)
            .collection("settings").document("pipeline").get().awaitOrNull()
        return CloudSnapshot(
            sessionPayloads = sessionSnap?.documents?.mapNotNull { it.getString("payload") }.orEmpty(),
            settingsPayload = settingsSnap?.getString("payload")
        )
    }

    fun listen(uid: String, onChange: (List<String>, String?) -> Unit): CloudListenHandle? {
        val db = firestoreOrNull() ?: return null
        if (uid.isBlank()) return null
        var sessionPayloads: List<String> = emptyList()
        var settingsPayload: String? = null
        val sessionsReg = db.collection("users").document(uid).collection("sessions")
            .addSnapshotListener { snap, _ ->
                sessionPayloads = snap?.documents?.mapNotNull { it.getString("payload") }.orEmpty()
                onChange(sessionPayloads, settingsPayload)
            }
        val settingsReg = db.collection("users").document(uid)
            .collection("settings").document("pipeline")
            .addSnapshotListener { snap, _ ->
                settingsPayload = snap?.getString("payload")
                onChange(sessionPayloads, settingsPayload)
            }
        return CloudListenHandle(listOf(sessionsReg, settingsReg))
    }

    private suspend fun <T> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resume(null) }
    }

    private fun authOrNull(): FirebaseAuth? = if (configured()) FirebaseAuth.getInstance() else null

    private fun firestoreOrNull(): FirebaseFirestore? = if (configured()) FirebaseFirestore.getInstance() else null

    private suspend fun authCall(
        call: (FirebaseAuth) -> com.google.android.gms.tasks.Task<*>
    ): Result<Unit> {
        val auth = authOrNull() ?: return Result.failure(IllegalStateException("Firebase is not set up"))
        return suspendCancellableCoroutine { cont ->
            call(auth)
                .addOnSuccessListener { if (cont.isActive) cont.resume(Result.success(Unit)) }
                .addOnFailureListener { if (cont.isActive) cont.resume(Result.failure(it)) }
        }
    }
}
