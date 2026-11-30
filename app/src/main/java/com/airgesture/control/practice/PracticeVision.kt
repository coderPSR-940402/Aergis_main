package com.airgesture.control.practice

import com.airgesture.control.CameraCoordinateTransform
import com.airgesture.control.ControlHandPreference
import com.airgesture.control.FingertipPatchTracker
import com.airgesture.control.HandObservation
import com.airgesture.control.HandOwnershipTracker
import com.airgesture.control.RgbaFrameData
import com.airgesture.control.VisionResultFreshnessPolicy
import com.airgesture.control.filtering.Point3D
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizerResult

/** Separate camera evidence and image identity for Practice, confined to the vision worker. */
internal class PracticeVision {
    private val ownership = HandOwnershipTracker()
    private var patch: FingertipPatchTracker? = null
    private var patchOwnerId: String? = null
    private var seededAtMs = 0L
    private var target: PracticeRuntime.CaptureTarget? = null
    private var rotation: Int? = null
    private var aspect: Float? = null

    fun sample(
        capture: PracticeRuntime.CaptureTarget,
        result: GestureRecognizerResult,
        pixels: RgbaFrameData?,
        preference: ControlHandPreference,
        timestamp: Long,
        observedUptimeMs: Long,
        rotationDegrees: Int,
        aspectRatio: Float,
        freshness: VisionResultFreshnessPolicy.Decision
    ): PracticeFrame {
        if (capture != target || rotation != rotationDegrees || aspect != aspectRatio) {
            ownership.reset()
            clearPatch()
            target = capture
            rotation = rotationDegrees
            aspect = aspectRatio
        }
        val depthScale = if (rotationDegrees % 180 == 0) aspectRatio else 1f
        val base = PracticeFrame(timestamp, observedUptimeMs, freshness.ageMs, null, emptyList(), aspectRatio, depthScale)
        if (!freshness.accepted || freshness.ageMs !in 0L..PracticeSession.FRESH_MS ||
            freshness.gapMs > PracticeSession.MAX_GAP_MS) {
            ownership.reset()
            clearPatch()
            return base.copy(accepted = false)
        }
        val hands = result.landmarks()
        if (hands.size > 1) {
            ownership.reset()
            clearPatch()
            return base.copy(ambiguous = true)
        }
        val hand = hands.singleOrNull()
        val upright = hand?.map { CameraCoordinateTransform.toUpright(it.x(), it.y(), it.z(), rotationDegrees) }
            ?: emptyList()
        val observed = base.copy(hand = upright)
        val palmWidth = observed.palmWidth()
        val handedness = when (result.handedness().singleOrNull()?.firstOrNull()?.categoryName()) {
            "Left" -> "Right"
            "Right" -> "Left"
            else -> "Unknown"
        }
        val observation = palmWidth?.let { width ->
            val index = upright[5]
            val pinky = upright[17]
            HandObservation(0, handedness, (index.x + pinky.x) * .5f, (index.y + pinky.y) * .5f, width)
        }
        val owner = ownership.select(listOfNotNull(observation), preference, timestamp)?.ownerId
        if (observation != null && owner == null) {
            clearPatch()
            return observed.copy(ambiguous = true)
        }
        if (capture.trial != PracticeTrial.ISOLATED_TIP || pixels == null) return observed.copy(ownerId = owner)

        if ((owner != null && patchOwnerId != null && owner != patchOwnerId) ||
            timestamp - seededAtMs > PracticeSession.TIP_ACQUISITION_MS) clearPatch()
        val tip = hand?.getOrNull(8)
        if (owner != null && tip != null && palmWidth != null &&
            TIP_ACQUISITION_JOINTS.all { upright[it].isVisible() } &&
            upright[5].distance2DTo(upright[8], aspectRatio) >= palmWidth * .25f) {
            val tracker = patch ?: FingertipPatchTracker().also { patch = it }
            tracker.seedNormalized(pixels.width, pixels.height, tip.x(), tip.y()) { x, y -> luminance(pixels, x, y) }
            if (tracker.hasReference) {
                patchOwnerId = owner
                seededAtMs = timestamp
                return observed.copy(ownerId = owner, tipCanAcquire = true)
            }
        }

        val imageTip = patch?.track(pixels.width, pixels.height) { x, y -> luminance(pixels, x, y) }
            ?.let { CameraCoordinateTransform.toUpright(it.x, it.y, 0f, rotationDegrees) }
            ?.let { Point3D(1f - it.x, it.y) }
        return observed.copy(ownerId = owner, imageTip = imageTip)
    }

    private fun clearPatch() {
        patch?.reset()
        patchOwnerId = null
        seededAtMs = 0L
    }

    private fun luminance(frame: RgbaFrameData, x: Int, y: Int): Float {
        val at = y * frame.rowStride + x * frame.pixelStride
        return ((frame.buffer.get(at).toInt() and 255) * .299f +
            (frame.buffer.get(at + 1).toInt() and 255) * .587f +
            (frame.buffer.get(at + 2).toInt() and 255) * .114f)
    }

    private companion object {
        val TIP_ACQUISITION_JOINTS = intArrayOf(0, 5, 6, 7, 8, 9, 13, 17)
    }
}
