package com.kineticcap.mocap.data

import java.io.File

/** A remote delete keeps the only copy of the frames for 30 days. */
const val TRASH_KEEP_MS = 30L * 24L * 60L * 60L * 1000L

fun trashFile(sessionsDir: File, id: String, deletedAtEpochMs: Long): File {
    val dir = File(sessionsDir, "deleted")
    dir.mkdirs()
    return File(dir, "$id.$deletedAtEpochMs.json")
}

fun expiredTrash(files: List<File>, nowEpochMs: Long, keepMs: Long = TRASH_KEEP_MS): List<File> =
    files.filter { file ->
        val stamp = file.nameWithoutExtension.substringAfterLast('.').toLongOrNull() ?: return@filter false
        nowEpochMs - stamp > keepMs
    }
