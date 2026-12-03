package com.kineticcap.mocap.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal fun readableAuthError(error: Throwable): String {
    val code = (error as? FirebaseAuthException)?.errorCode
    return when (code) {
        "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
            "This Gmail address already has an email and password account. Sign in with that password first."
        "ERROR_CREDENTIAL_ALREADY_IN_USE" ->
            "This Google account is already used by another sign-in."
        else -> error.message ?: "Could not sign in."
    }
}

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

    /**
     * Shows the Google account picker, then signs that account into Firebase Auth.
     * Firestore continues to use the Firebase user id, so the same Google account
     * on another phone opens the same folder.
     */
    suspend fun signInWithGoogle(activityContext: Context): Result<Unit> {
        if (!configured()) {
            return Result.failure(IllegalStateException("Google sign-in is not set up. Add google-services.json."))
        }
        val serverClientId = webClientId()
            ?: return Result.failure(
                IllegalStateException("Add the app SHA-1 in Firebase, then download google-services.json again.")
            )
        return try {
            val credentialManager = CredentialManager.create(activityContext)
            val googleOption = GetSignInWithGoogleOption.Builder(serverClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()
            val result = credentialManager.getCredential(activityContext, request)
            val credential = result.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return Result.failure(IllegalStateException("Choose a Google account to continue."))
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCredential = GoogleAuthProvider.getCredential(google.idToken, null)
            authCall { it.signInWithCredential(firebaseCredential) }
        } catch (_: GetCredentialCancellationException) {
            Result.failure(IllegalStateException("Google sign-in was canceled."))
        } catch (_: NoCredentialException) {
            Result.failure(IllegalStateException("No Google account is available on this phone."))
        } catch (error: GetCredentialException) {
            Result.failure(IllegalStateException(error.errorMessage?.toString() ?: "Google sign-in failed."))
        }
    }

    fun signOut() {
        authOrNull()?.signOut()
    }

    private fun webClientId(): String? {
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (id == 0) return null
        return context.getString(id).takeIf { it.isNotBlank() }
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
            OutboxDrainer.KIND_LAB_PROJECT -> db.collection("users").document(uid).collection("labProjects").document(entry.entityId)
            OutboxDrainer.KIND_LAB_RUN -> db.collection("users").document(uid).collection("labRuns").document(entry.entityId)
            else -> {
                onDone(false)
                return
            }
        }
        val fields = linkedMapOf<String, Any>(
            "payload" to entry.payloadJson,
            "updatedAtEpochMs" to entry.enqueuedAtEpochMs
        )
        if (entry.kind == OutboxDrainer.KIND_SESSION) {
            runCatching { fields.putAll(sessionCloudExtras(entry.payloadJson)) }
        }
        doc.set(fields)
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
