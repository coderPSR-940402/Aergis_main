package com.airgesture.control

import java.io.File

internal data class SavedRecording(val id: String, val complete: Boolean)

/** Local evidence catalog. Called on the recording worker, never on the camera/UI thread. */
internal object RecordingLibrary {
    const val MAX_SESSIONS = 20
    const val MAX_BYTES = 100L * 1024L * 1024L
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1_000L

    private fun directories(root: File) = root.listFiles().orEmpty()
        .filter { it.isDirectory && (File(it, "frames.jsonl").isFile || complete(it)) }

    fun list(root: File): List<SavedRecording> = directories(root)
        .sortedByDescending { it.name }
        .map { SavedRecording(it.name, complete(it)) }

    fun removeExpired(root: File, activeDirectory: File?, nowMs: Long = System.currentTimeMillis()) {
        directories(root).filter { it != activeDirectory && nowMs - it.lastModified() > MAX_AGE_MS }
            .forEach { check(it.deleteRecursively()) { "Could not remove expired recording" } }
    }

    fun enforceRetention(root: File, activeDirectory: File? = null, nowMs: Long = System.currentTimeMillis()) {
        removeExpired(root, activeDirectory, nowMs)
        val recordings = directories(root).sortedBy { it.lastModified() }
        val sizes = recordings.associateWith { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        var bytes = sizes.values.sum()
        var count = recordings.size
        for (directory in recordings) {
            if (bytes <= MAX_BYTES && count <= MAX_SESSIONS) break
            if (directory == activeDirectory) continue
            check(directory.deleteRecursively()) { "Could not remove old recording" }
            bytes -= sizes.getValue(directory)
            count--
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
