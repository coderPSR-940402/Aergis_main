package com.airgesture.control
import com.airgesture.control.filtering.Point3D
import org.junit.Assert.*
import org.junit.Test

class DirectMotionControllerTest {
    @Test fun unarmedRepositionNeverDispatches() {
        val c = DirectMotionController()
        repeat(100) { assertNull(c.process(Point3D(it / 100f, .5f), .2f, 1f, it * 20L, "a", 0L, true)) }
    }
    @Test fun detectorReturnsOnlyTheDirectionAndConsumesTheClutch() {
        for ((x, y, direction) in listOf(
            Triple(.3f, .5f, ArmedMotionDirection.LEFT),
            Triple(.7f, .5f, ArmedMotionDirection.RIGHT),
            Triple(.5f, .3f, ArmedMotionDirection.UP),
            Triple(.5f, .7f, ArmedMotionDirection.DOWN)
        )) {
            val controller = DirectMotionController()
            controller.arm("owner", 3L, 0L)
            assertNull(controller.process(Point3D(.5f, .5f), .2f, 1f, 0L, "owner", 3L, true))
            assertNull(controller.process(Point3D(.5f, .5f), .2f, 1f, 150L, "owner", 3L, true))
            assertEquals(direction, controller.process(Point3D(x, y), .2f, 1f, 300L, "owner", 3L, true))
            assertFalse(controller.active)
            assertNull(controller.process(Point3D(x, y), .2f, 1f, 350L, "owner", 3L, true))
        }
    }
    @Test fun lossOwnerEpochAndStalenessCancel() {
        for (mode in 0..3) {
            val c=DirectMotionController(); c.arm("a",0,0)
            c.process(Point3D(.5f,.5f),.2f,1f,0,"a",0,true)
            c.process(Point3D(.5f,.5f),.2f,1f,150,"a",0,true)
            assertNull(c.process(Point3D(.8f,.5f),.2f,1f,if(mode==3) 500 else 250,
                if(mode==0) "b" else "a",if(mode==1) 1 else 0,mode!=2))
            assertFalse(c.active)
        }
    }
}
