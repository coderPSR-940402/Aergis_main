package com.airgesture.control

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream

/** Streaming Matroska. Independent, sized clusters, unknown segment length, millisecond ticks.
 * Each block ends with an unmodified JPEG so replay can seek without a platform extractor. */
internal class EvidenceMovie(out: OutputStream, width: Int, height: Int) {
    private val stream = DataOutputStream(out)
    private var last = -1L

    private fun DataOutputStream.element(id: Int, bytes: ByteArray) {
        for (shift in 24 downTo 0 step 8) if (id ushr shift != 0) writeByte(id ushr shift)
        require(bytes.size < 0x0fffffff)
        writeInt(0x10000000 or bytes.size)
        write(bytes)
    }

    private fun group(body: DataOutputStream.() -> Unit) =
        ByteArrayOutputStream().apply { DataOutputStream(this).body() }.toByteArray()

    private fun DataOutputStream.uint(id: Int, value: Int) = element(id, group { writeInt(value) })

    init {
        stream.element(0x1a45dfa3, group {
            element(0x4282, "matroska".toByteArray())
            uint(0x4287, 4)
            uint(0x4285, 2)
        })
        stream.writeInt(0x18538067)
        stream.writeLong(0x01ffffffffffffff)
        stream.element(0x1549a966, group {
            uint(0x2ad7b1, 1000000)
            element(0x4d80, "Aergis".toByteArray())
            element(0x5741, "Aergis".toByteArray())
        })
        stream.element(0x1654ae6b, group {
            element(0xae, group {
                uint(0xd7, 1)
                uint(0x73c5, 1)
                uint(0x83, 1)
                element(0x86, "V_MJPEG".toByteArray())
                element(0xe0, group { uint(0xb0, width); uint(0xba, height) })
            })
        })
    }

    fun append(ms: Long, jpeg: ByteArray): Int {
        require(ms > last && ms <= Int.MAX_VALUE)
        last = ms
        // Timestamp (9 bytes), SimpleBlock header (5), track/timecode/key flag (4).
        stream.writeInt(0x1f43b675)
        stream.writeInt(0x10000000 or (18 + jpeg.size))
        stream.uint(0xe7, ms.toInt())
        stream.writeByte(0xa3)
        stream.writeInt(0x10000000 or (4 + jpeg.size))
        stream.writeInt(0x81000080.toInt())
        val offset = stream.size()
        stream.write(jpeg)
        return offset
    }
}
