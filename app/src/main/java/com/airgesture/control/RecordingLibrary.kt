package com.airgesture.control

import java.io.File

internal data class SavedRecording(val id: String, val complete: Boolean)

/** Local evidence catalog. Called on the recording worker, never on the camera/UI thread. */
internal object RecordingLibrary {
    const val MAX_SESSIONS = 20
    const val MAX_BYTES = 100L * 1024L * 1024L
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1_000L

    fun list(root: File): List<SavedRecording> = root.listFiles().orEmpty()
        .filter { it.isDirectory && (File(it, "frames.jsonl").isFile || complete(it)) }
        .sortedByDescending { it.name }
        .map { SavedRecording(it.name, complete(it)) }

    /** Remove only old, completed/interrupted recordings; never delete the active session. */
    fun enforceRetention(root: File, activeDirectory: File? = null, nowMs: Long = System.currentTimeMillis()) {
        val active = activeDirectory?.canonicalFile
        val candidates = root.listFiles().orEmpty()
            .filter { it.isDirectory && (File(it, "frames.jsonl").isFile || complete(it)) }
            .filter { it.canonicalFile != active }
            .sortedBy { it.lastModified() }
            .toMutableList()
        val expired = candidates.filter { nowMs - it.lastModified() > MAX_AGE_MS }
        expired.forEach { it.deleteRecursively() }
        candidates.removeAll(expired.toSet())
        var totalBytes = candidates.sumOf { it.walkTopDown().filter { file -> file.isFile }.sumOf { file -> file.length() } }
        while (candidates.size > MAX_SESSIONS || totalBytes > MAX_BYTES) {
            val oldest = candidates.removeFirstOrNull() ?: break
            totalBytes -= oldest.walkTopDown().filter { file -> file.isFile }.sumOf { file -> file.length() }
            oldest.deleteRecursively()
        }
    }

    fun open(root: File, id: String): DiagnosticExport {
        require(id.isNotBlank() && id == File(id).name && id != "." && id != "..") { "Invalid recording ID" }
        val directory = File(root, id)
        require(directory.canonicalFile.parentFile == root.canonicalFile && directory.isDirectory) { "Recording not found" }
        return if (complete(directory)) DiagnosticExport(File(directory, "report.pdf"), File(directory, "recording.zip"))
        else DiagnosticSession.recover(directory).finish(0L)
    }

    private fun complete(directory: File): Boolean = listOf("recording.zip", "report.pdf").all {
        File(directory, it).let { file -> file.isFile && file.length() > 0 }
    }
}
