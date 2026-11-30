package com.airgesture.control

import com.airgesture.control.filtering.Point3D
import com.airgesture.control.filtering.PoseGeometryEvidenceEvaluator
import org.junit.Assert.*
import org.junit.Test

class GestureVisibilityTest {
    private val evaluator = PoseGeometryEvidenceEvaluator()

    @Test fun customCommandAndNeutralIgnoreUnusedDistalJoints() {
        val points = LandmarkGestureRecognizerTest.pose(RegisteredGesture.FOUR_FINGERS).toMutableList()
        points[7] = Point3D(Float.NaN, Float.NaN, Float.NaN)
        points[19] = Point3D(1.1f, .5f)
        assertFalse(evaluator.evaluate(points).accepted)
        assertTrue(evaluator.evaluateGesture(points, RegisteredGesture.FOUR_FINGERS).accepted)
        assertTrue(evaluator.evaluateGesture(points, null).accepted)
    }

    @Test fun thumbOrientationRequiresDifferentJointsFromVictory() {
        val points = LandmarkGestureRecognizerTest.pose(RegisteredGesture.FOUR_FINGERS).toMutableList()
        points[3] = Point3D(Float.NaN, .5f)
        assertTrue(evaluator.evaluateGesture(points, RegisteredGesture.VICTORY).accepted)
        assertFalse(evaluator.evaluateGesture(points, RegisteredGesture.THUMB_UP).accepted)
        assertFalse(evaluator.evaluateGesture(points, RegisteredGesture.THUMB_DOWN).accepted)
        assertFalse(evaluator.evaluateGesture(points, null).accepted)
    }

    @Test fun relevantTipsCannotDisappearFromAnyOriginallyRegisteredPose() {
        for (gesture in RegisteredGesture.entries.filterNot { it.isSupplemental }) for (joint in listOf(4, 8, 12, 16, 20)) {
            val points = LandmarkGestureRecognizerTest.pose(RegisteredGesture.FOUR_FINGERS).toMutableList()
            points[joint] = Point3D(Float.NaN, .5f)
            assertFalse("$gesture requires tip $joint", evaluator.evaluateGesture(points, gesture).accepted)
        }
    }

    @Test fun optionalDetectorGeometryRejectsItsMissingJoints() {
        val valid = LandmarkGestureRecognizerTest.pose(RegisteredGesture.FOUR_FINGERS)
        for (gesture in RegisteredGesture.supplemental) {
            val required = listOf(4, 5, 8, 12, 17) +
                if (gesture == RegisteredGesture.THUMB_INDEX_CONTACT) emptyList() else listOf(0, 9)
            for (joint in required) {
                val hand = valid.toMutableList().apply { this[joint] = Point3D(Float.NaN, .5f) }
                assertFalse("$gesture requires joint $joint", evaluator.evaluateGesture(hand, gesture).accepted)
                val contact = SupplementalGestureGeometry.contact(hand, 1f, 1f)
                val tilt = SupplementalGestureGeometry.tilt(hand, 1f)
                assertTrue("$gesture needs the missing joint in its temporal detector",
                    contact == null || (gesture != RegisteredGesture.THUMB_INDEX_CONTACT && tilt == null))
            }
        }
    }
}
