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
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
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
    val settingsPayload: String? = null,
    /** Highest `updatedAtEpochMs` seen, the cursor for the next incremental pull. */
    val newestUpdatedAtEpochMs: Long = 0L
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
class FirebaseSyncGateway(context: Context) {
    private val context: Context = context.applicationContext

    /** Whether google-services.json was baked into this build. Decided once per process. */
    fun configured(): Boolean = configuredInProcess ?: synchronized(Companion) {
        configuredInProcess ?: detectConfigured().also { configuredInProcess = it }
    }

    private fun detectConfigured(): Boolean {
        val id = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        if (id == 0) return false
        return try {
            FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        } catch (_: Throwable) {
            false
        }
    }

    /** A network that reached the internet (not a captive portal). */
    fun online(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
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
        } catch (_: GoogleIdTokenParsingException) {
            Result.failure(IllegalStateException("Google returned an unreadable sign-in token. Try again."))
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

    /** Writes one queued row. False on any failure or after [NETWORK_TIMEOUT_MS]; the row stays queued. */
    suspend fun push(uid: String, entry: OutboxEntry): Boolean {
        val db = firestoreOrNull() ?: return false
        val user = db.collection("users").document(uid)
        val doc = when (entry.kind) {
            OutboxDrainer.KIND_SESSION -> user.collection("sessions").document(entry.entityId)
            OutboxDrainer.KIND_SETTINGS -> user.collection("settings").document("pipeline")
            else -> return false
        }
        val fields = linkedMapOf<String, Any>(
            "payload" to entry.payloadJson,
            "updatedAtEpochMs" to entry.enqueuedAtEpochMs
        )
        if (entry.kind == OutboxDrainer.KIND_SESSION) {
            runCatching { fields.putAll(sessionCloudExtras(entry.payloadJson)) }
        }
        return doc.set(fields).awaitSucceeded()
    }

    /**
     * Documents changed since [sinceEpochMs] (inclusive, so a document written in the same millisecond
     * on another phone is not missed; applying it twice is a no-op).
     */
    suspend fun pull(uid: String, sinceEpochMs: Long = 0L): CloudSnapshot {
        val db = firestoreOrNull() ?: return CloudSnapshot()
        if (uid.isBlank()) return CloudSnapshot()
        val user = db.collection("users").document(uid)
        val sessionSnap = user.collection("sessions")
            .whereGreaterThanOrEqualTo("updatedAtEpochMs", sinceEpochMs)
            .get().awaitOrNull()
        val settingsSnap = user.collection("settings").document("pipeline").get().awaitOrNull()
        val docs = sessionSnap?.documents.orEmpty()
        return CloudSnapshot(
            sessionPayloads = docs.mapNotNull { it.getString("payload") },
            settingsPayload = settingsSnap?.getString("payload"),
            newestUpdatedAtEpochMs = docs.maxOfOrNull { it.getLong("updatedAtEpochMs") ?: 0L } ?: sinceEpochMs
        )
    }

    /**
     * Live changes in the user's folder. Delivers only documents that changed, skips this phone's own
     * pending writes (their echo is already applied locally), and reports a listener error once so the
     * caller can re-attach.
     */
    fun listen(
        uid: String,
        onChange: (sessionPayloads: List<String>, settingsPayload: String?) -> Unit,
        onError: (Throwable) -> Unit
    ): CloudListenHandle? {
        val db = firestoreOrNull() ?: return null
        if (uid.isBlank()) return null
        val user = db.collection("users").document(uid)
        val sessionsReg = user.collection("sessions").addSnapshotListener { snap, error ->
            if (error != null) {
                onError(error)
                return@addSnapshotListener
            }
            if (snap == null || snap.metadata.hasPendingWrites()) return@addSnapshotListener
            val changed = snap.documentChanges.mapNotNull { it.document.getString("payload") }
            if (changed.isNotEmpty()) onChange(changed, null)
        }
        val settingsReg = user.collection("settings").document("pipeline").addSnapshotListener { snap, error ->
            if (error != null) {
                onError(error)
                return@addSnapshotListener
            }
            if (snap == null || snap.metadata.hasPendingWrites()) return@addSnapshotListener
            snap.getString("payload")?.let { onChange(emptyList(), it) }
        }
        return CloudListenHandle(listOf(sessionsReg, settingsReg))
    }

    private suspend fun Task<*>.awaitSucceeded(): Boolean = withTimeoutOrNull(NETWORK_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { if (cont.isActive) cont.resume(true) }
            addOnFailureListener { if (cont.isActive) cont.resume(false) }
        }
    } ?: false

    private suspend fun <T> Task<T>.awaitOrNull(): T? = withTimeoutOrNull(NETWORK_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            addOnFailureListener { if (cont.isActive) cont.resume(null) }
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

    private companion object {
        const val NETWORK_TIMEOUT_MS = 20_000L

        @Volatile
        var configuredInProcess: Boolean? = null
    }
}
