package com.airgesture.control
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class PrecisionDragControllerTest {
    @Test fun rejectedCancellationKeepsNativeOwnershipAndLateCallbacksCannotRestart() {
        val calls=mutableListOf<Pair<GestureDescription,AccessibilityService.GestureResultCallback>>()
        val outcomes=mutableListOf<ActionDispatchOutcome>()
        var accept=true
        val c=PrecisionDragController(Handler(Looper.getMainLooper()), {g,cb->calls.add(g to cb);accept}, {true}, outcomes::add)
        val point=PointerCoordinateMapper.Point(50f,50f)
        c.update(point,true,0,SystemClock.uptimeMillis())
        val down=calls.single(); down.second.onCompleted(down.first)
        accept=false; c.cancel()
        assertTrue(c.isBusy)
        c.update(point,false,0,SystemClock.uptimeMillis())
        c.update(point,true,0,SystemClock.uptimeMillis())
        assertEquals(2,calls.size)
        down.second.onCompleted(down.first)
        assertTrue(c.isBusy)
        assertFalse(outcomes.contains(ActionDispatchOutcome.CANCELLED))
    }
    @Test fun acknowledgedCancellationIsIdempotent() {
        val calls=mutableListOf<Pair<GestureDescription,AccessibilityService.GestureResultCallback>>()
        val outcomes=mutableListOf<ActionDispatchOutcome>()
        val c=PrecisionDragController(Handler(Looper.getMainLooper()), {g,cb->calls.add(g to cb);true}, {true}, outcomes::add)
        c.update(PointerCoordinateMapper.Point(50f,50f),true,0,SystemClock.uptimeMillis())
        c.cancel()
        val cancel=calls.last()
        cancel.second.onCancelled(cancel.first); cancel.second.onCompleted(cancel.first)
        assertEquals(listOf(ActionDispatchOutcome.SUBMITTED,ActionDispatchOutcome.CANCELLED),outcomes)
        assertFalse(c.isBusy)
    }

    @Test fun lostCallbackCannotBeKeptAliveByFreshPositions() {
        val calls = mutableListOf<AccessibilityService.GestureResultCallback>()
        val outcomes = mutableListOf<ActionDispatchOutcome>()
        val controller = PrecisionDragController(Handler(Looper.getMainLooper()),
            { _, callback -> calls.add(callback) }, { true }, outcomes::add)
        repeat(7) {
            controller.update(PointerCoordinateMapper.Point(50f + it, 50f), true, 0, SystemClock.uptimeMillis())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
        assertEquals(2, calls.size)
        calls.last().onCancelled(null)
        controller.update(PointerCoordinateMapper.Point(20f, 20f), false, 1, SystemClock.uptimeMillis())
        controller.update(PointerCoordinateMapper.Point(20f, 20f), true, 1, SystemClock.uptimeMillis())
        calls.first().onCancelled(null)
        assertTrue(controller.isBusy)
        assertEquals(3, calls.size)
    }

    @Test fun temporaryGapFreezesAndLongGapRetriesRejectedCancellation() {
        val calls = mutableListOf<AccessibilityService.GestureResultCallback>()
        val outcomes = mutableListOf<ActionDispatchOutcome>()
        val controller = PrecisionDragController(Handler(Looper.getMainLooper()),
            { _, callback -> calls.add(callback); calls.size != 3 }, { true }, outcomes::add)
        controller.update(PointerCoordinateMapper.Point(50f, 50f), true, 0, SystemClock.uptimeMillis())
        calls.single().onCompleted(null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(190))
        assertEquals(1, calls.size)
        controller.update(PointerCoordinateMapper.Point(60f, 50f), true, 0, SystemClock.uptimeMillis())
        calls.last().onCompleted(null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(550))
        assertEquals(4, calls.size)
        assertTrue(controller.isBusy)
        calls.last().onCancelled(null)
        assertFalse(controller.isBusy)
        assertEquals(ActionDispatchOutcome.CANCELLED, outcomes.last())
    }
}
