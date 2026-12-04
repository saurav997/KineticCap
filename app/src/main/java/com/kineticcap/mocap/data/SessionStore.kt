package com.kineticcap.mocap.data

import com.kineticcap.mocap.domain.model.CaptureSession
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File

/**
 * Session files on this phone.
 *
 * - `sessions/{id}.json` is the whole take, frames included. It is written once, when the take is
 *   saved, and is never rewritten by sync.
 * - `sessions/index/{id}.json` is the same session without frames. The session list reads only these,
 *   so listing never decodes pose frames. A header is the source of truth for metadata (title, QC, sync policy);
 *   cloud updates change the header only.
 * - `sessions/deleted/` keeps a remote delete for 30 days (see [trashFile]).
 * - `sessions/corrupt/` keeps a file that could not be decoded, instead of silently dropping it.
 *
 * Writes are atomic ([writeAtomically]) and serialized by one process-wide lock, because the UI,
 * the Firestore listener and the sync worker can all write the same session.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class SessionStore(private val root: File) {

    private val indexDir: File get() = File(root, "index").apply { mkdirs() }
    private val corruptDir: File get() = File(root, "corrupt").apply { mkdirs() }
    private val trashDir: File get() = File(root, "deleted")

    suspend fun <T> locked(block: suspend () -> T): T = LOCK.withLock { block() }

    /** Writes the take and its header. */
    fun writeSession(session: CaptureSession) {
        root.mkdirs()
        writeAtomically(fullFile(session.id)) { AppJson.storage.encodeToStream(session, it) }
        writeHeader(session)
    }

    fun writeHeader(session: CaptureSession) {
        val header = if (session.frames.isEmpty()) session else session.copy(frames = emptyList())
        writeAtomically(headerFile(session.id)) { AppJson.storage.encodeToStream(header, it) }
    }

    fun readHeader(id: String): CaptureSession? = decodeOrQuarantine(headerFile(id))

    /** The header's metadata with the take's frames. A session synced from another phone has no frames here. */
    fun readSession(id: String): CaptureSession? {
        val header = readHeader(id) ?: return null
        val full = decodeOrQuarantine(fullFile(id)) ?: return header
        return header.copy(frames = full.frames)
    }

    /**
     * Every session header, newest first. A take saved before headers existed gets its header now,
     * and [onHeaderCreated] runs once for it.
     */
    fun listHeaders(onHeaderCreated: (CaptureSession) -> Unit): List<CaptureSession> {
        val headers = HashMap<String, CaptureSession>()
        indexDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty().forEach { file ->
            decodeOrQuarantine(file)?.let { headers[it.id] = it }
        }
        root.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty().forEach { file ->
            val id = file.nameWithoutExtension
            if (id in headers) return@forEach
            val legacy = decodeOrQuarantine(file) ?: return@forEach
            writeHeader(legacy)
            headers[legacy.id] = legacy.copy(frames = emptyList())
            onHeaderCreated(legacy)
        }
        return headers.values.sortedByDescending { it.createdAtEpochMs }
    }

    fun delete(id: String) {
        fullFile(id).delete()
        headerFile(id).delete()
    }

    /** Moves a session to the 30-day trash, with the latest header metadata and any frames on this phone. */
    fun moveToTrash(id: String, deletedAtEpochMs: Long) {
        val session = readSession(id) ?: return
        writeAtomically(trashFile(root, id, deletedAtEpochMs)) { AppJson.storage.encodeToStream(session, it) }
        delete(id)
    }

    fun purgeExpiredTrash(nowEpochMs: Long) {
        val files = trashDir.listFiles()?.toList() ?: return
        expiredTrash(files, nowEpochMs).forEach { it.delete() }
    }

    private fun fullFile(id: String) = File(root, "$id.json")

    private fun headerFile(id: String) = File(indexDir, "$id.json")

    private fun decodeOrQuarantine(file: File): CaptureSession? {
        if (!file.isFile || file.isTempFile()) return null
        return runCatching {
            file.inputStream().buffered(64 * 1024).use { AppJson.storage.decodeFromStream<CaptureSession>(it) }
        }.getOrElse {
            val dest = File(corruptDir, "${file.parentFile?.name}-${file.name}")
            runCatching { file.copyTo(dest, overwrite = true); file.delete() }
            null
        }
    }

    private companion object {
        val LOCK = Mutex()
    }
}
