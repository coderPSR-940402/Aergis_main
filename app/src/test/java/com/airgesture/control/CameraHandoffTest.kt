package com.airgesture.control

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

class CameraHandoffTest {
    @Test fun busyAnalyzerSeparatesExecutorDelayFromCameraDelivery() {
        var now = 100L
        val pending = ArrayDeque<Runnable>()
        val executor = CameraAnalyzerExecutor(Executor { pending.add(it) }) { now }
        val delays = mutableListOf<Long>()
        executor.execute { delays.add(executor.delayMs) }
        now += 15
        executor.execute { delays.add(executor.delayMs) }
        now += 2
        pending.removeFirst().run()
        now += 3
        pending.removeFirst().run()
        assertEquals(listOf(17L, 5L), delays)
    }

    @Test fun onlyOverwrittenWaitingFramesCountAsIntentionalSkips() {
        val pending = ArrayDeque<Runnable>()
        val processor = LatestFrameProcessor<AutoCloseable>(Executor { pending.add(it) }, {}, { throw it })
        var released = 0
        repeat(4) { processor.offer(AutoCloseable { released++ }) }
        assertEquals(3L, processor.replacements)
        pending.removeFirst().run()
        processor.offer(AutoCloseable { released++ })
        processor.close()
        processor.offer(AutoCloseable { released++ })
        assertEquals(3L, processor.replacements)
        assertEquals(6, released)
    }
}
