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

    /** Rotate old evidence while keeping the export offered to the user available. */
    fun enforceRetention(root: File, protectedDirectory: File, nowMs: Long = System.currentTimeMillis()) {
        val protected = protectedDirectory.canonicalFile
        val recordings = root.listFiles().orEmpty()
            .filter { it.isDirectory && (File(it, "frames.jsonl").isFile || complete(it)) }
            .sortedBy { it.lastModified() }
        val sizes = recordings.associateWith { directory ->
            directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        var totalBytes = sizes.values.sum()
        var count = recordings.size
        for (directory in recordings) {
            if (directory.canonicalFile == protected) continue
            val expired = nowMs - directory.lastModified() > MAX_AGE_MS
            if ((expired || count > MAX_SESSIONS || totalBytes > MAX_BYTES) && directory.deleteRecursively()) {
                count--
                totalBytes -= sizes.getValue(directory)
            }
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
