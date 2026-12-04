package com.kineticcap.mocap.data

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val TEMP_SUFFIX = ".tmp"

/**
 * Writes [target] so a crash or a concurrent reader sees either the old file or the new one,
 * never a truncated one: the bytes go to a temp file, are synced to disk, then renamed over the target.
 */
internal fun writeAtomically(target: File, write: (OutputStream) -> Unit) {
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, target.name + TEMP_SUFFIX)
    FileOutputStream(temp).use { raw ->
        val buffered = raw.buffered(64 * 1024)
        write(buffered)
        buffered.flush()
        raw.fd.sync()
    }
    try {
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

internal fun writeTextAtomically(target: File, text: String) =
    writeAtomically(target) { it.write(text.toByteArray(Charsets.UTF_8)) }

internal fun File.isTempFile(): Boolean = name.endsWith(TEMP_SUFFIX)
