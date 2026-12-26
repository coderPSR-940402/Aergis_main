package com.airgesture.control

import android.graphics.Color
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticCameraImageTest {
    @Test fun smallerPreviewCanReuseWorkspaceWithoutMutatingPendingRecordingBitmap() {
        val source = ByteBuffer.allocateDirect(24)
        repeat(6) { source.putInt(0xff0000ff.toInt()) }
        val recording = DiagnosticCameraImage.decodeRgba(source, 3, 2, 12, 4, 90, 960)
        // The new source has a shorter row and no trailing padding.
        val preview = ByteBuffer.allocateDirect(4).apply { putInt(0x0000ffff) }
        val mirror = DiagnosticCameraImage.decodeRgba(preview, 1, 1, 4, 4, 270, 480)
        assertEquals(Color.BLUE, mirror.getPixel(0, 0))
        for (y in 0..2) for (x in 0..1) assertEquals(Color.RED, recording.getPixel(x, y))
        assertEquals(4, preview.position())
        assertEquals(24, source.position())
    }
}
