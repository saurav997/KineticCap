package com.kineticcap.mocap.multiview

import android.content.Context
import android.graphics.Bitmap
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class CaptureRigMode(val label: String) {
    SINGLE_PHONE("Single phone"),
    TWO_PHONES("Two phones")
}

enum class TwoPhoneRole {
    NONE,
    HUB,
    GUEST
}

enum class TwoPhoneStage {
    IDLE,
    HUB_SHOWING_QR,
    GUEST_SCANNING_QR,
    GUEST_DISCOVERING_HUB,
    PAIRED_READY,
    WAITING_PEER_START,
    RECORDING_SYNCED,
    TRANSFERRING_KC2V,
    SOLVING_DLT,
    COMPLETED,
    ERROR
}

data class TwoPhoneUiState(
    val rigMode: CaptureRigMode = CaptureRigMode.SINGLE_PHONE,
    val role: TwoPhoneRole = TwoPhoneRole.NONE,
    val stage: TwoPhoneStage = TwoPhoneStage.IDLE,
    val trialId: String? = null,
    val shortTrialId: String = "",
    val qrBitmap: Bitmap? = null,
    val statusText: String = "Pair two phones on the same Wi-Fi to triangulate 3D pose.",
    val localReadyToStart: Boolean = false,
    val peerReadyToStart: Boolean = false,
    val hubPort: Int = 0
) {
    val isTwoPhoneActive: Boolean get() = rigMode == CaptureRigMode.TWO_PHONES
    val isScanningQr: Boolean get() = stage == TwoPhoneStage.GUEST_SCANNING_QR
    val locksBackWidestZoom: Boolean get() = rigMode == CaptureRigMode.TWO_PHONES
}

/**
 * Rolling 3-second pre-start landmark ring buffer (`docs/triangulation_spec.md` §2.6)
 * so an arm-raise performed slightly before the second phone taps Record is preserved.
 */
class PreRollLandmarkRing(private val windowMs: Long = 3_000L, private val maxFrames: Int = 120) {
    private val deque = ArrayDeque<PoseFrame>(maxFrames)

    @Synchronized
    fun push(frame: PoseFrame) {
        if (frame.landmarks.size < 33) return
        deque.addLast(frame)
        while (deque.size > maxFrames) {
            deque.removeFirst()
        }
        pruneOld(frame.timestampMs)
    }

    @Synchronized
    fun drainSnapshot(): List<PoseFrame> {
        val out = ArrayList(deque)
        deque.clear()
        return out
    }

    @Synchronized
    fun clear() {
        deque.clear()
    }

    private fun pruneOld(latestTsMs: Long) {
        while (deque.isNotEmpty() && (latestTsMs - deque.peekFirst().timestampMs) > windowMs) {
            deque.removeFirst()
        }
    }
}

/**
 * Coordinates QR pairing, `_kineticcap._tcp` DNS-SD service discovery matching `trialId`,
 * dual-press start/stop synchronization, and post-Stop little-endian `KC2V` stream transfer
 * (`docs/triangulation_spec.md` §§1–8).
 */
class TwoPhoneCoordinator(
    private val context: Context?,
    private val scope: CoroutineScope,
    private val onSyncedRecordingStart: (trialId: String, role: TwoPhoneRole) -> Unit,
    private val onRemoteStopRequested: () -> Unit,
    private val onGuestKc2vReceivedOnHub: (trialId: String, guestStream: PoseStreamSoA) -> Unit,
    private val onPeerDisconnectedDuringTrial: (message: String) -> Unit
) {
    companion object {
        const val SERVICE_TYPE = "_kineticcap._tcp."
        private const val MSG_HELLO = 1
        private const val MSG_WELCOME = 2
        private const val MSG_READY_START = 3
        private const val MSG_GO_RECORD = 4
        private const val MSG_STOP_NOW = 5
        private const val MSG_KC2V_BLOB = 6
    }

    private val _state = MutableStateFlow(TwoPhoneUiState())
    val state: StateFlow<TwoPhoneUiState> = _state.asStateFlow()

    private val nsdManager: NsdManager? = context?.getSystemService(NsdManager::class.java)
    private var multicastLock: WifiManager.MulticastLock? = null

    private var serverSocket: ServerSocket? = null
    private var peerSocket: Socket? = null
    private var socketOut: DataOutputStream? = null
    private var ioJob: Job? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val trialClosedIntentionally = AtomicBoolean(false)
    @Volatile
    var clockOffsetGuestMinusHubNs: Long = 0L
        private set

    fun setRigMode(mode: CaptureRigMode) {
        if (mode == CaptureRigMode.SINGLE_PHONE) {
            teardownNetwork()
            _state.value = TwoPhoneUiState(rigMode = CaptureRigMode.SINGLE_PHONE)
        } else if (_state.value.rigMode != CaptureRigMode.TWO_PHONES) {
            _state.value = TwoPhoneUiState(
                rigMode = CaptureRigMode.TWO_PHONES,
                statusText = "Choose Start as hub to show a QR code, or Scan hub QR on the guest phone."
            )
        }
    }

    /**
     * Hub mints one `trialId`, renders its `kineticcap://join?v=1&trialId=<uuid>` QR,
     * opens a local TCP listener, and advertises `_kineticcap._tcp` with TXT `trialId`.
     */
    fun startAsHub(customTrialId: String? = null): Int {
        teardownNetwork()
        trialClosedIntentionally.set(false)
        val mintedId = customTrialId?.let { UUID.fromString(it).toString() } ?: UUID.randomUUID().toString()
        val qrBmp = runCatching { QrPairingHelper.generateJoinQrBitmap(mintedId, 512) }.getOrNull()

        val server = ServerSocket(0)
        serverSocket = server
        val port = server.localPort

        acquireMulticastLock()
        registerHubNsdService(mintedId, port)

        _state.value = TwoPhoneUiState(
            rigMode = CaptureRigMode.TWO_PHONES,
            role = TwoPhoneRole.HUB,
            stage = TwoPhoneStage.HUB_SHOWING_QR,
            trialId = mintedId,
            shortTrialId = mintedId.take(8),
            qrBitmap = qrBmp,
            statusText = "Scan this QR code from the second phone on the same Wi-Fi.",
            hubPort = port
        )

        ioJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val client = server.accept()
                client.tcpNoDelay = true
                peerSocket = client
                val input = DataInputStream(client.getInputStream())
                val output = DataOutputStream(client.getOutputStream())
                socketOut = output

                // Handshake: Guest sends MSG_HELLO(trialId, guestElapsedNs)
                val msgType = input.readByte().toInt()
                if (msgType != MSG_HELLO) {
                    throw IllegalStateException("Unexpected handshake byte: $msgType")
                }
                val guestTrialId = readUtf8(input)
                val guestNs = input.readLong()
                if (!guestTrialId.equals(mintedId, ignoreCase = true)) {
                    client.close()
                    return@runCatching
                }
                val hubNs = SystemClock.elapsedRealtimeNanos()
                clockOffsetGuestMinusHubNs = guestNs - hubNs

                synchronized(output) {
                    output.writeByte(MSG_WELCOME)
                    writeUtf8(output, mintedId)
                    output.writeLong(hubNs)
                    output.flush()
                }

                _state.update {
                    it.copy(
                        stage = TwoPhoneStage.PAIRED_READY,
                        statusText = "Paired on trial ${mintedId.take(8)}. Tap Record on both phones, then raise both arms once."
                    )
                }

                listenPeerLoop(input, mintedId, TwoPhoneRole.HUB)
            }.onFailure {
                handleUnexpectedDisconnect()
            }
        }
        return port
    }

    /**
     * Opens Guest QR scan mode on the live rear camera.
     */
    fun beginGuestQrScan() {
        teardownNetwork()
        trialClosedIntentionally.set(false)
        _state.value = TwoPhoneUiState(
            rigMode = CaptureRigMode.TWO_PHONES,
            role = TwoPhoneRole.GUEST,
            stage = TwoPhoneStage.GUEST_SCANNING_QR,
            statusText = "Point the rear camera at the hub phone's QR code, or paste the trial UUID."
        )
    }

    /**
     * Accepts a scanned QR payload (`kineticcap://join?v=1&trialId=<uuid>`) or raw UUID fallback (`§2.5`)
     * and begins `_kineticcap._tcp` discovery filtered strictly to that `trialId`.
     */
    fun submitGuestJoinInput(rawInput: String): Boolean {
        val parsed = JoinQrCodec.parseTrialId(rawInput)
            ?: runCatching { UUID.fromString(rawInput.trim()).toString() }.getOrNull()
            ?: return false

        _state.update {
            it.copy(
                rigMode = CaptureRigMode.TWO_PHONES,
                role = TwoPhoneRole.GUEST,
                stage = TwoPhoneStage.GUEST_DISCOVERING_HUB,
                trialId = parsed,
                shortTrialId = parsed.take(8),
                statusText = "Searching Wi-Fi for hub trial ${parsed.take(8)}..."
            )
        }
        acquireMulticastLock()
        discoverHubByTrialId(parsed)
        return true
    }

    /**
     * Direct TCP connect used once DNS-SD resolves the matching `trialId` service (and directly by tests).
     */
    fun connectGuestToHubEndpoint(host: InetAddress, port: Int, trialId: String) {
        ioJob?.cancel()
        trialClosedIntentionally.set(false)
        _state.update {
            it.copy(
                rigMode = CaptureRigMode.TWO_PHONES,
                role = TwoPhoneRole.GUEST,
                stage = TwoPhoneStage.GUEST_DISCOVERING_HUB,
                trialId = trialId,
                shortTrialId = trialId.take(8),
                statusText = "Connecting to hub ${trialId.take(8)}..."
            )
        }

        ioJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val sock = Socket(host, port)
                sock.tcpNoDelay = true
                peerSocket = sock
                val input = DataInputStream(sock.getInputStream())
                val output = DataOutputStream(sock.getOutputStream())
                socketOut = output

                val t0Ns = SystemClock.elapsedRealtimeNanos()
                synchronized(output) {
                    output.writeByte(MSG_HELLO)
                    writeUtf8(output, trialId)
                    output.writeLong(t0Ns)
                    output.flush()
                }

                val replyType = input.readByte().toInt()
                if (replyType != MSG_WELCOME) {
                    throw IllegalStateException("Hub rejected handshake ($replyType)")
                }
                val confirmedId = readUtf8(input)
                val hubNs = input.readLong()
                val t1Ns = SystemClock.elapsedRealtimeNanos()
                val oneWayNs = (t1Ns - t0Ns) / 2L
                clockOffsetGuestMinusHubNs = (t0Ns + oneWayNs) - hubNs

                if (!confirmedId.equals(trialId, ignoreCase = true)) {
                    throw IllegalStateException("Trial ID mismatch")
                }

                stopNsdDiscovery()
                _state.update {
                    it.copy(
                        stage = TwoPhoneStage.PAIRED_READY,
                        statusText = "Connected to hub ${trialId.take(8)}. Tap Record on both phones, then raise both arms once."
                    )
                }

                listenPeerLoop(input, trialId, TwoPhoneRole.GUEST)
            }.onFailure {
                handleUnexpectedDisconnect()
            }
        }
    }

    /**
     * Called when the local user presses Record while paired (`docs/triangulation_spec.md` §2.6):
     * "Either phone can press Record. Both start when the second press arrives."
     */
    fun onLocalRecordPressed() {
        val snap = _state.value
        val tid = snap.trialId ?: return
        if (snap.stage != TwoPhoneStage.PAIRED_READY && snap.stage != TwoPhoneStage.WAITING_PEER_START) return

        val peerAlreadyReady = snap.peerReadyToStart
        _state.update {
            it.copy(
                localReadyToStart = true,
                stage = if (peerAlreadyReady) TwoPhoneStage.RECORDING_SYNCED else TwoPhoneStage.WAITING_PEER_START,
                statusText = if (peerAlreadyReady) {
                    "Recording on both phones. Raise both arms once, then perform the movement."
                } else {
                    "Ready. Tap Record on the other phone to start both cameras together."
                }
            )
        }

        scope.launch(Dispatchers.IO) {
            sendControlByte(if (peerAlreadyReady) MSG_GO_RECORD else MSG_READY_START)
            if (peerAlreadyReady) {
                onSyncedRecordingStart(tid, snap.role)
            }
        }
    }

    /**
     * Called when Stop is pressed on either phone (`docs/triangulation_spec.md` §2.7).
     */
    fun notifyPeerStop() {
        scope.launch(Dispatchers.IO) {
            sendControlByte(MSG_STOP_NOW)
        }
    }

    /**
     * Sends the single little-endian `KC2V` binary stream from Guest to Hub after Stop (`§5`).
     */
    suspend fun sendGuestKc2vStream(stream: PoseStreamSoA): Boolean {
        _state.update {
            it.copy(
                stage = TwoPhoneStage.TRANSFERRING_KC2V,
                statusText = "Sending 2D landmark stream to hub phone..."
            )
        }
        val out = socketOut ?: run {
            _state.update {
                it.copy(stage = TwoPhoneStage.ERROR, statusText = MultiviewTriangulator.ERR_OTHER_PHONE_LEFT)
            }
            return false
        }

        return runCatching {
            val payload = Kc2vCodec.encode(stream)
            synchronized(out) {
                out.writeByte(MSG_KC2V_BLOB)
                out.writeInt(payload.size)
                out.write(payload)
                out.flush()
            }
            trialClosedIntentionally.set(true)
            _state.update {
                it.copy(
                    stage = TwoPhoneStage.COMPLETED,
                    localReadyToStart = false,
                    peerReadyToStart = false,
                    statusText = "Landmark stream sent to hub (${payload.size / 1024} KB). Local monocular backup saved."
                )
            }
            true
        }.getOrElse {
            _state.update {
                it.copy(stage = TwoPhoneStage.ERROR, statusText = MultiviewTriangulator.ERR_OTHER_PHONE_LEFT)
            }
            false
        }
    }

    fun markHubSolving() {
        _state.update {
            it.copy(
                stage = TwoPhoneStage.SOLVING_DLT,
                statusText = "Triangulating 3D skeleton on hub CPU..."
            )
        }
    }

    fun markHubCompleted(summaryMessage: String) {
        trialClosedIntentionally.set(true)
        _state.update {
            it.copy(
                stage = TwoPhoneStage.COMPLETED,
                localReadyToStart = false,
                peerReadyToStart = false,
                statusText = summaryMessage
            )
        }
    }

    fun markHubError(errorMessage: String) {
        trialClosedIntentionally.set(true)
        _state.update {
            it.copy(
                stage = TwoPhoneStage.ERROR,
                localReadyToStart = false,
                peerReadyToStart = false,
                statusText = errorMessage
            )
        }
    }

    private fun listenPeerLoop(input: DataInputStream, trialId: String, role: TwoPhoneRole) {
        while (!Thread.currentThread().isInterrupted) {
            val cmd = try {
                input.readByte().toInt()
            } catch (_: Throwable) {
                handleUnexpectedDisconnect()
                return
            }

            when (cmd) {
                MSG_READY_START -> {
                    val localAlreadyReady = _state.value.localReadyToStart
                    if (localAlreadyReady) {
                        _state.update {
                            it.copy(
                                peerReadyToStart = true,
                                stage = TwoPhoneStage.RECORDING_SYNCED,
                                statusText = "Recording on both phones. Raise both arms once, then perform the movement."
                            )
                        }
                        sendControlByte(MSG_GO_RECORD)
                        onSyncedRecordingStart(trialId, role)
                    } else {
                        _state.update {
                            it.copy(
                                peerReadyToStart = true,
                                stage = TwoPhoneStage.WAITING_PEER_START,
                                statusText = "Other phone is armed. Tap Record here to start both cameras."
                            )
                        }
                    }
                }

                MSG_GO_RECORD -> {
                    if (_state.value.stage != TwoPhoneStage.RECORDING_SYNCED) {
                        _state.update {
                            it.copy(
                                localReadyToStart = true,
                                peerReadyToStart = true,
                                stage = TwoPhoneStage.RECORDING_SYNCED,
                                statusText = "Recording on both phones. Raise both arms once, then perform the movement."
                            )
                        }
                        onSyncedRecordingStart(trialId, role)
                    }
                }

                MSG_STOP_NOW -> {
                    if (_state.value.stage == TwoPhoneStage.RECORDING_SYNCED) {
                        _state.update {
                            it.copy(
                                stage = TwoPhoneStage.TRANSFERRING_KC2V,
                                statusText = if (role == TwoPhoneRole.HUB) {
                                    "Waiting for guest landmark stream..."
                                } else {
                                    "Stopping and sending landmark stream..."
                                }
                            )
                        }
                        onRemoteStopRequested()
                    }
                }

                MSG_KC2V_BLOB -> {
                    val length = input.readInt()
                    if (length <= 0 || length > 64 * 1024 * 1024) {
                        handleUnexpectedDisconnect()
                        return
                    }
                    val bytes = ByteArray(length)
                    input.readFully(bytes)
                    trialClosedIntentionally.set(true)
                    val decoded = runCatching { Kc2vCodec.decode(bytes) }.getOrNull()
                    if (decoded == null) {
                        markHubError(MultiviewTriangulator.ERR_OTHER_PHONE_LEFT)
                    } else {
                        onGuestKc2vReceivedOnHub(trialId, decoded)
                    }
                    return
                }
            }
        }
    }

    private fun handleUnexpectedDisconnect() {
        if (trialClosedIntentionally.get()) return
        val cur = _state.value
        if (cur.stage == TwoPhoneStage.RECORDING_SYNCED ||
            cur.stage == TwoPhoneStage.TRANSFERRING_KC2V ||
            cur.stage == TwoPhoneStage.WAITING_PEER_START ||
            cur.stage == TwoPhoneStage.PAIRED_READY
        ) {
            _state.update {
                it.copy(
                    stage = TwoPhoneStage.ERROR,
                    localReadyToStart = false,
                    peerReadyToStart = false,
                    statusText = MultiviewTriangulator.ERR_OTHER_PHONE_LEFT
                )
            }
            onPeerDisconnectedDuringTrial(MultiviewTriangulator.ERR_OTHER_PHONE_LEFT)
        }
    }

    private fun sendControlByte(code: Int) {
        val out = socketOut ?: return
        runCatching {
            synchronized(out) {
                out.writeByte(code)
                out.flush()
            }
        }
    }

    private fun registerHubNsdService(trialId: String, port: Int) {
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "KineticCap-${trialId.take(8)}"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("trialId", trialId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun discoverHubByTrialId(expectedTrialId: String) {
        val mgr = nsdManager ?: return
        stopNsdDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_kineticcap._tcp")) return
                mgr.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val attrBytes = resolved.attributes["trialId"]
                        val advTrialId = attrBytes?.let { String(it, StandardCharsets.UTF_8) }
                        val nameMatchesFallback = advTrialId == null &&
                            resolved.serviceName.endsWith(expectedTrialId.take(8), ignoreCase = true)
                        if (advTrialId.equals(expectedTrialId, ignoreCase = true) || nameMatchesFallback) {
                            val host = resolved.host ?: return
                            connectGuestToHubEndpoint(host, resolved.port, expectedTrialId)
                        }
                    }
                })
            }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun stopNsdDiscovery() {
        val mgr = nsdManager
        val disc = discoveryListener
        discoveryListener = null
        if (mgr != null && disc != null) {
            runCatching { mgr.stopServiceDiscovery(disc) }
        }
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = context?.applicationContext?.getSystemService(WifiManager::class.java) ?: return
        multicastLock = wifi.createMulticastLock("KineticCapNsd").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    fun teardownNetwork() {
        trialClosedIntentionally.set(true)
        stopNsdDiscovery()
        val mgr = nsdManager
        val reg = registrationListener
        registrationListener = null
        if (mgr != null && reg != null) {
            runCatching { mgr.unregisterService(reg) }
        }
        runCatching { peerSocket?.close() }
        peerSocket = null
        socketOut = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        ioJob?.cancel()
        ioJob = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
    }

    private fun writeUtf8(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        out.writeShort(bytes.size)
        out.write(bytes)
    }

    private fun readUtf8(input: DataInputStream): String {
        val len = input.readUnsignedShort()
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }
}
