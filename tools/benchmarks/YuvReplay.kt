package com.airgesture.control

import java.nio.ByteBuffer

fun main() {
    val width = 640
    val height = 480
    for (padding in listOf(0, 16)) {
        val planes = List(3) { channel ->
            val stride = (if (channel == 0) width else width / 2) + padding
            val size = stride * (if (channel == 0) height else height / 2)
            val data = ByteBuffer.allocateDirect(size)
            data.put(ByteArray(size) { (it * 31 + channel * 71).toByte() }).flip()
            Yuv420Pixels.Plane(data, stride, 1)
        }
        val old = planes.map { ReferencePixels.Plane(it.buffer, it.rowStride, it.pixelStride) }
        val scratch = Array(2) { ByteBuffer.allocate(width * height * 3 / 2) }
        val output = Array(2) { ByteBuffer.allocateDirect(width * height * 4) }
        val times = Array(4) { LongArray(500) }
        repeat(700) { pass ->
            for (side in 0..1) {
                val i = (side + pass) % 2
                val start = System.nanoTime()
                val copy: Long
                if (i == 0) {
                    val frame = ReferencePixels.copy(width, height, old, scratch[i])
                    copy = System.nanoTime() - start
                    frame.writeRgba(output[i])
                } else {
                    val frame = Yuv420Pixels.copy(width, height, planes, scratch[i])
                    copy = System.nanoTime() - start
                    frame.writeRgba(output[i])
                }
                val total = System.nanoTime() - start
                if (pass >= 200) {
                    times[i][pass - 200] = copy
                    times[i + 2][pass - 200] = total
                }
            }
            check(output[0] == output[1])
        }
        times.forEachIndexed { i, samples ->
            samples.sort()
            val stage = if (i < 2) "copy" else "copy+rgba"
            val build = if (i % 2 == 0) "baseline" else "candidate"
            println("padding=$padding $stage $build p50/p95/max ns ${samples[249]}/${samples[474]}/${samples.last()}")
        }
    }
}
