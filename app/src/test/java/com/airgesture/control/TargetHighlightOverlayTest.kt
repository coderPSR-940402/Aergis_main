package com.airgesture.control
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class TargetHighlightOverlayTest {
    @Test fun refreshingTheSameDrawnHighlightDoesNotRevokeVisibility() {
        val overlay = TargetHighlightOverlay(RuntimeEnvironment.getApplication())
        val bounds = Rect(10,10,100,100)
        assertTrue(overlay.show(bounds, 7L))
        draw(overlay)
        val drawnAt = overlay.drawnAt(7L)
        assertNotNull(drawnAt)
        assertTrue(overlay.show(bounds, 7L))
        assertEquals(drawnAt, overlay.drawnAt(7L))
        overlay.hide()
    }

    @Test fun identicalBoundsForAnotherTargetRequireAnotherDraw() {
        val overlay = TargetHighlightOverlay(RuntimeEnvironment.getApplication())
        val bounds = Rect(10,10,100,100)
        assertTrue(overlay.show(bounds, 7L))
        draw(overlay)
        assertNotNull(overlay.drawnAt(7L))
        assertTrue(overlay.show(bounds, 8L))
        assertNull(overlay.drawnAt(7L))
        assertNull(overlay.drawnAt(8L))
        draw(overlay)
        assertNotNull(overlay.drawnAt(8L))
        overlay.hide()
        assertNull(overlay.drawnAt(8L))
    }
    @Test fun offscreenTargetCannotCreateAnAuthorizedHighlight() {
        val overlay=TargetHighlightOverlay(RuntimeEnvironment.getApplication())
        assertFalse(overlay.show(Rect(-500,-500,-400,-400)))
        assertFalse(overlay.isVisible)
        overlay.hide()
    }

    private fun draw(overlay: TargetHighlightOverlay) {
        val view = TargetHighlightOverlay::class.java.getDeclaredField("view").apply { isAccessible = true }
            .get(overlay) as View
        view.layout(0, 0, 200, 200)
        view.draw(Canvas(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)))
    }
}
