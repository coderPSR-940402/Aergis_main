package com.airgesture.control
import org.junit.Assert.*
import org.junit.Test
class FingertipPatchTrackerTest {
    // Smooth sampled noise gives a unique feature that can be translated continuously.
    private val smooth by lazy {
        val weights = intArrayOf(1, 4, 6, 4, 1)
        FloatArray(120 * 120) { i ->
            val x = i % 120
            val y = i / 120
            var total = 0f
            for (dy in -2..2) for (dx in -2..2) {
                total += weights[dx + 2] * weights[dy + 2] *
                    texture((x + dx).coerceIn(0, 119), (y + dy).coerceIn(0, 119))
            }
            total / 256f
        }
    }

    private fun translated(x: Int, y: Int, dx: Float = 0f, dy: Float = 0f): Float {
        val sx = (x - dx).coerceIn(0f, 119f)
        val sy = (y - dy).coerceIn(0f, 119f)
        val ix = sx.toInt()
        val iy = sy.toInt()
        val fx = sx - ix
        val fy = sy - iy
        val nx = (ix + 1).coerceAtMost(119)
        val ny = (iy + 1).coerceAtMost(119)
        val top = (1 - fx) * smooth[iy * 120 + ix] + fx * smooth[iy * 120 + nx]
        val bottom = (1 - fx) * smooth[ny * 120 + ix] + fx * smooth[ny * 120 + nx]
        return (1 - fy) * top + fy * bottom
    }

    @Test fun fractionalTranslationsImproveOnIntegerRoundingInBothDirections() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120, 120, 60, 60) { x, y -> translated(x, y) }
        for ((dx, dy) in listOf(.35f to -.3f, -3.4f to 2.3f, .35f to -.3f)) {
            val point = requireNotNull(tracker.track(120, 120) { x, y -> translated(x, y, dx, dy) })
            assertEquals(60 + dx, point.x * 120, .20f)
            assertEquals(60 + dy, point.y * 120, .20f)
        }
    }

    @Test fun fractionalHoldStaysStillAndFineMotionEventuallyAdvances() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120, 120, 60, 60) { x, y -> translated(x, y) }
        fun observe(dx: Float, noisePhase: Int) = requireNotNull(tracker.track(120, 120) { x, y ->
            translated(x, y, dx, .3f) + ((x + y + noisePhase) % 3 - 1) * .15f
        })
        val held = observe(.4f, 0)
        for (phase in 1..6) assertEquals(held, observe(.4f, phase))
        var moved = held
        for (step in 1..36) moved = observe(.4f + .025f * step, step)
        assertTrue((moved.x - held.x) * 120 > .6f)
    }

    @Test fun clippedPeakKeepsIntegerPositionAndInvalidTextureCannotSeed() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120, 120, 0, 60) { x, y -> translated(x, y) }
        val edge = requireNotNull(tracker.track(120, 120) { x, y -> translated(x, y, 0f, .25f) })
        assertEquals(0f, edge.x, 0f)
        assertEquals(.5f, edge.y, 0f)
        tracker.seed(120, 120, 60, 60) { _, _ -> Float.NaN }
        assertFalse(tracker.hasReference)
    }

    @Test fun nearPerfectStationaryMatchDoesNotTurnSensorNoiseIntoMotion() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120, 120, 60, 60) { x, y -> translated(x, y) }
        for (frame in 0..3) {
            val point = requireNotNull(tracker.track(120, 120) { x, y ->
                translated(x, y) + ((x + y + frame) % 3 - 1) * .15f
            })
            assertEquals(.5f, point.x, 0f)
            assertEquals(.5f, point.y, 0f)
        }
    }

    @Test fun normalizedRightAndBottomEndpointsCanRecoverBackIntoTheImage() {
        for ((nx,ny,dx,dy) in listOf(
            listOf(1f,.5f,-3f,0f), listOf(.5f,1f,0f,-3f), listOf(1f,1f,-3f,-3f))) {
            val tracker = FingertipPatchTracker()
            tracker.seedNormalized(120,120,nx,ny,::texture)
            val point = tracker.track(120,120) { x,y ->
                texture((x-dx.toInt()).coerceIn(0,119),(y-dy.toInt()).coerceIn(0,119))
            }
            assertNotNull("An accepted normalized border tip ($nx,$ny) must seed recovery",point)
            val expectedX = if (nx == 1f) 116f/120f else .5f
            val expectedY = if (ny == 1f) 116f/120f else .5f
            assertEquals(expectedX,point!!.x,.0001f)
            assertEquals(expectedY,point.y,.0001f)
        }
    }

    @Test fun invalidNormalizedTipRevokesThePreviousTemplateWithoutReadingPixels() {
        for ((nx,ny) in listOf(Float.NaN to .5f,.5f to Float.POSITIVE_INFINITY,
            -.001f to .5f,1.001f to .5f,.5f to -.001f,.5f to 1.001f)) {
            val tracker = FingertipPatchTracker()
            tracker.seed(120,120,50,50,::texture)
            tracker.seedNormalized(120,120,nx,ny) { _,_ -> fail("Invalid model input cannot read pixels"); 0f }
            assertNull("Invalid input must not retain an earlier template",tracker.track(120,120,::texture))
        }
    }

    @Test fun visibleFingertipAtAnyImageBorderRetainsItsExactOffset() {
        for ((px,py) in listOf(0 to 50, 119 to 50, 50 to 0, 50 to 119, 0 to 0, 119 to 119)) {
            val tracker = FingertipPatchTracker()
            fun bounded(x:Int,y:Int):Float {
                assertTrue(x in 0..119 && y in 0..119)
                return texture(x,y)
            }
            tracker.seed(120,120,px,py,::bounded)
            val still = tracker.track(120,120,::bounded)
            assertNotNull("Visible border tip ($px,$py) needs an in-bounds appearance patch",still)
            assertEquals(px/120f,still!!.x,.0001f)
            assertEquals(py/120f,still.y,.0001f)
        }
    }
    @Test fun edgeTemplateCanFollowVisibleFingertipBackIntoTheFrame() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120,120,0,50,::texture)
        val point = tracker.track(120,120) { x,y -> texture((x-3).coerceAtLeast(0),y) }
        assertNotNull(point)
        assertEquals(3/120f,point!!.x,.0001f)
        assertEquals(50/120f,point.y,.0001f)
    }
    @Test fun incompleteImagesAndOffCameraTipsCannotSeedAppearanceEvidence() {
        for ((w,h,px,py) in listOf(listOf(16,120,8,50),listOf(120,16,50,8),
            listOf(120,120,-1,50),listOf(120,120,120,50))) {
            val tracker = FingertipPatchTracker()
            tracker.seed(w,h,px,py) { _,_ -> fail("Invalid seed cannot read camera pixels"); 0f }
            assertNull(tracker.track(w,h,::texture))
        }
    }
    private val pixels = java.util.Random(317L).let { random -> FloatArray(120*120) { random.nextInt(256).toFloat() } }
    private fun texture(x:Int,y:Int):Float = pixels[y*120+x]
    @Test fun fullPixelSearchReadsEachSourcePixelAtMostOnce() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120,120,50,50,::texture)
        var reads = 0
        val point = tracker.track(120,120) { x,y -> reads++; texture(x-1,y) }
        assertNotNull(point)
        assertTrue("A 49-center search plus 8-pixel margins fits in 65x65 source reads: $reads",reads <= 4225)
    }
    @Test fun exactTextureSurvivesOddPixelMotionOnEitherAxis() {
        for ((dx,dy) in listOf(1 to 0, 0 to -1, 3 to 5, -5 to 3)) {
            val tracker = FingertipPatchTracker()
            tracker.seed(120,120,50,50,::texture)
            val point = tracker.track(120,120) { x,y -> texture(x-dx,y-dy) }
            assertNotNull("Exact translation ($dx,$dy) must not be skipped", point)
            assertEquals((50+dx)/120f,point!!.x,.0001f)
            assertEquals((50+dy)/120f,point.y,.0001f)
        }
    }
    @Test fun clippedSearchNearEdgeStillIncludesTheLastKnownCenter() {
        val tracker = FingertipPatchTracker()
        tracker.seed(120,120,9,50,::texture)
        val point = tracker.track(120,120,::texture)
        assertNotNull("Clipping the search must not change pixel parity",point)
        assertEquals(9/120f,point!!.x,.0001f)
    }
    @Test fun clippedSearchStaysInsideSmallAndRectangularFrames() {
        for ((w,h) in listOf(17 to 17, 35 to 29, 120 to 80)) {
            for (cx in listOf(8,9,w-10,w-9).filter { it in 8 until w-8 }) {
                for (cy in listOf(8,9,h-10,h-9).filter { it in 8 until h-8 }) {
                    fun bounded(x: Int,y: Int): Float {
                        assertTrue(x in 0 until w && y in 0 until h)
                        return texture(x,y)
                    }
                    val tracker = FingertipPatchTracker()
                    tracker.seed(w,h,cx,cy,::bounded)
                    val point = tracker.track(w,h,::bounded)
                    assertNotNull(point)
                    assertEquals(cx.toFloat()/w,point!!.x,.0001f)
                    assertEquals(cy.toFloat()/h,point.y,.0001f)
                }
            }
        }
    }
    @Test fun immutableTextureTracksTranslationWithoutAnAgeTimer() {
        val t=FingertipPatchTracker(); t.seed(120,120,50,50,::texture)
        repeat(30) { val p=t.track(120,120) { x,y -> texture(x-4,y-2) }; assertNotNull(p); assertEquals(54f/120,p!!.x,.001f) }
    }
    @Test fun repeatedTextureIsRejectedInsteadOfGuessing() {
        val t=FingertipPatchTracker()
        fun repeated(x:Int,y:Int):Float = ((x*73856093 xor y*19349663) and 255).toFloat()
        t.seed(120,120,50,50,::repeated)
        assertNull(t.track(120,120) { x,y -> repeated(x-4,y-2) })
    }
    @Test fun flatOccludedOrAmbiguousEvidenceCannotMove() {
        val t=FingertipPatchTracker(); t.seed(120,120,50,50,::texture)
        assertNull(t.track(120,120) { _,_ -> 100f })
        t.seed(120,120,50,50) { _,_ -> 100f }
        assertNull(t.track(120,120,::texture))
    }

    @Test fun largerCameraFramesPermitOrdinaryFingertipTravelBetweenSlowResults() {
        val w = 640; val h = 480
        val pixels = java.util.Random(317L).let { r -> FloatArray(w * h) { r.nextInt(256).toFloat() } }
        fun sample(x: Int, y: Int) = pixels[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        val tracker = FingertipPatchTracker()
        tracker.seed(w, h, 100, 200, ::sample)
        val point = tracker.track(w, h) { x, y -> sample(x - 40, y - 30) }
        assertNotNull("Search distance must scale with the camera image, not stop at 24 pixels", point)
        assertEquals(140f / w, point!!.x, .0001f)
        assertEquals(230f / h, point.y, .0001f)
    }

    @Test fun isolatedFingertipKeepsMovingWhenTheRestOfTheHandDisappears() {
        val texture = java.util.Random(317L).let { r -> FloatArray(21 * 21) { r.nextInt(256).toFloat() } }
        fun scene(x: Int, y: Int, dx: Int, palmVisible: Boolean): Float {
            val px = x - 60 - dx + 10; val py = y - 40 + 10
            return when {
                px in 0..20 && py in 0..20 -> texture[py * 21 + px]
                palmVisible && x in 40..80 && y in 60..110 -> 160f
                else -> 80f
            }
        }
        val tracker = FingertipPatchTracker()
        tracker.seed(120, 120, 60, 40) { x, y -> scene(x, y, 0, true) }
        repeat(60) { i ->
            val dx = 1 + i % 12
            val point = tracker.track(120, 120) { x, y -> scene(x, y, dx, false) }
            assertNotNull("A missing palm must not stop the established fingertip image track", point)
            assertEquals((60 + dx) / 120f, point!!.x, .0001f)
            assertEquals(40f / 120f, point.y, .0001f)
        }
    }
}
