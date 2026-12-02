package com.kineticcap.mocap.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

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

    fun listen(uid: String, onPayloads: (List<String>, String?) -> Unit): ListenerRegistration? {
        val db = firestoreOrNull() ?: return null
        return db.collection("users").document(uid).collection("sessions")
            .addSnapshotListener { snap, _ ->
                val payloads = snap?.documents?.mapNotNull { it.getString("payload") }.orEmpty()
                onPayloads(payloads, null)
            }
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
