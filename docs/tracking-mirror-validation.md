# Continuous Diagnostics in Tracking Mirror

The local feature branch started from main and the GitHub CI comparison ref
`baseline-successful-apk` at `e423926325597138ff756483fa7159dbe8a3877a`.
The evidence ledger separately records owner acceptance associated with CI 50.
The identity of phone build 532 remains unknown.

Keep Aergis visible with the camera running. Open Tracking Mirror and tap
**Start Diagnostics**. Leave control and binding settings as desired. Use the
target below the image to observe a real response. It changes its text on down,
hold (500 ms), release or cancel and moves a dot on drag. This is a touch
callback surface. A physical tap can also reach it. No event is injected by
the diagnostic code. Tap **Stop Diagnostics**, then Replay or Export. Tap
the saved status with the down arrow to revisit an earlier session.
Sharing is explicit. Uninstall or clearing app storage removes private data.

## Evidence contract v1

* Extract the ZIP and read report.txt. Open replay.html in a current Chromium
  browser and choose the extracted camera.mkv and timeline.jsonl together.
  The in-app viewer opens them automatically. Pause, step or scrub. Review
  unannotated footage first. Toggle landmarks and expand the exact trace.
  Events within 250 ms are context only. Verify target callbacks against
  requested pixel coordinates, touch times and actual movement. A platform
  completion cannot verify an external app reaction. No footage-based
  classifier runs. Unclear or out-of-view attempts remain inconclusive.
* Timeline rows use kind and ms. Order by ms rather than line number. The
  origin is elapsedRealtimeOriginMs. Sensor REALTIME timestamps are floored
  to milliseconds (under 1 ms quantization). Otherwise use analyzer arrival
  as PTS. Sensor offset spread measures jitter only. Absolute exposure delay
  remains unknown. Source sensorNs is a decimal string. frameId pairs that
  value and analyzer arrival, independent of clock offset. requestId joins
  action requests and outcomes where available. Legacy timestampMs and
  eventUptimeMs are uptime, resultTimestampMs uses the model sample clock.
  A video row gives the JPEG byte offset and size. No result is carried
  forward. Missing analysis means the frame had no analysis trace, which
  may also reflect dropped telemetry. A no-hand result requires inference_end.
* Surface H.264 VideoCapture could offload encoding and record independently
  of CameraX analysis, but requires another supported stream combination and
  introduces encoder PTS calibration, possible FPS renegotiation and container
  finalization risk. A byte-buffer AVC encoder adds color conversion and
  codec-specific buffering. This implementation keeps CameraX RGBA and
  KEEP_ONLY_LATEST unchanged. It tees the owned packed copy before pending
  inference replacement. The analyzer performs one extra copy into one of
  three independent leases. The writer rotates, mirrors and JPEG-encodes each
  image, then writes an independent Matroska cluster. This trades space for
  exact per-image joins and recovery. CameraX can still lose exposures before
  ingress. Sensor and footage gaps are indicators, never a count of unseen
  attempts. Sustained A54 coverage is unverified.
* Private files live in files/continuous/UUID. 512 pending entries, three
  pixel buffers (8 MiB each maximum), 10 minutes or 256 MiB raw, checked at
  250 ms intervals with room for export plus 48 MiB. Allow for queued work
  at cutoff and the second copy in the ZIP. Previous runs are preserved.
  Missing ZIP on restart triggers re-export from the flushed prefix. A torn
  tail can be lost. Rotation ends the run. Background, screen lock, mirror
  close and camera stop finalize partial runs. The legacy Testing Tools
  library and JPEG session format are independent.

## Verification and A54 gate

Run `bash gradlew testDebugUnitTest --tests '*ContinuousDiagnosticsTest'`
then `python3 tools/check_continuous_fixture.py` with FFmpeg installed.
The generated fixture has synthetic opposing fingertips, empty primary model
results, one unprocessed frame and a deliberate 132 ms gap. This isolates
capture, timing and replay. It cannot establish real hand visibility on A54.

Predeclared A54 budget for matched off/on runs with the mirror open, fixed
lighting, same camera, build, orientation, bindings and thermal conditions:

* Aim for 30 fps or better. Require at least 29 effective fps, no gaps over
  50 ms, zero recorder drops and at most 5% analyzer cadence loss.
* Allow at most 10 ms p95 increase for camera-to-applied-hotspot and
  camera-to-action-request, and 100 ms absolute p95 to pointer decision.
  Treat absent or uncalibrated samples as inconclusive. Compare PSS, Java
  heap, footage and timeline bytes/minute. Record sample counts and check
  camera timestamps separately from callback times.
* Run 60 seconds off, then on. Include idle/no hand, ten quick attempts,
  edges, ordinary taps, sustained drag and fingertip loss. Use the same
  system profiler for both performance runs. Count attempts independently
  from clean footage. Have a blind reviewer locate a normal pinch, a visible
  unaccepted pinch and a drag from the ZIP alone. Record the last observed
  stage, its timestamp and any target change. If no unaccepted pinch is
  visible, mark it NOT EXERCISED or INCONCLUSIVE. Repeat with a forced
  interruption and reopen the mirror to recover. No device gate is claimed.

---

# Historical notes on Tracking mirror and camera lifetime repair

Reference: `baseline-successful-apk` resolved from GitHub on 2026-10-08 to
`4f3147cc68341be456e8c47b5794699edade5f9a`. This records the reference used for
this change; future work must resolve the moving baseline again.

## Cause and repair

`GestureRecognitionEngine` wrapped CameraX's underlying Android image in
`MediaImageBuilder`. Closing the resulting `MPImage` closed that borrowed image
before `TestingTools.onFrame` decoded it. Decode exceptions were discarded and
the mirror kept a black or previous image. This also compromised saved camera
samples. CameraX explicitly requires the application to close the `ImageProxy`,
not its borrowed Android image.

Inference now uses an owned, reusable, packed RGBA buffer copied from the
CameraX output plane. Row padding is removed without changing the plane's
position or limit. The input remains unrotated/unmirrored for MediaPipe; image
processing options rotate inference, and the existing coordinate transform
projects landmarks into the upright mirror. Only the analyzer closes CameraX's
image. Buffer reuse is valid for the existing synchronous VIDEO inference mode;
an asynchronous inference migration must revisit this ownership contract.

The diagnostic decoder reads a rewound duplicate, reports invalid/truncated
planes, and cannot silently retain a previous successful frame after failure.
The mirror marks a frame older than one second as stalled, dims it, and stops
drawing its landmarks. Its periodic redraw detects a stall without requiring
another camera callback.

## Calibration and recording

- Green skeleton: selected pointer hand. Cyan: other detected hands.
- Yellow landmark 8: aiming fingertip. Magenta landmarks 4 and 12: thumb/middle
  pinch endpoints. Numbers identify all landmarks on the selected hand.
- White box: the active calibration reach, or the actual default mapper's 2%
  inset. Unmirrored calibration profiles are reflected into mirror coordinates.
- The footer reports frame age, detected hands, gesture/pointer feedback,
  selected hand/rejection, raw and mapped coordinates, pinch ratio and touch
  phase, cursor position and action eligibility.
- Drag the header, use +/− to expand/shrink, and × to hide. The whole camera
  frame is fitted without cropping. The mirror itself does not arm controls.
- Legacy Testing Tools recording remains explicit and local: all eligible analyzed-frame telemetry
  and camera samples up to 2 fps, not full-rate video. JPEGs now retain up to
  960 pixels on their longest edge at quality 90. Each sample is paired with
  timestamped landmarks/geometry in `frames.jsonl`; raw JPEGs are not annotated.
- Starting a recording no longer deletes any older or failed session. The
  ten-minute/18,000-frame limit and bounded writer queue remain. Users should
  export valuable sessions and manage app storage; uninstalling/clearing app
  data still removes app-private recordings.

## Camera lifecycle

Stopping capture immediately prevents publication and invalidates tracking.
Native recognizer disposal is queued after inference on its own executor,
preserving GPU thread affinity. Repeated/delayed disposal cannot reset a new
session. A provider callback arriving after stop cannot bind a camera or unbind
another session. The service releases only its own analysis use case.

The analysis target rotation follows the default display, including 180-degree
changes. Rotation invalidates pending actions and cancels an active touch.

## Verification and device acceptance

Run:

```sh
./gradlew test :app:lint :app:assembleDebug :app:assembleRelease
python3 tools/test_preview_signing.py
git diff --check
```

Regression coverage includes padded RGBA packing, buffer position independence,
camera/input ownership, diagnostic failure visibility, recording preservation,
JPEG dimensions/export, actual canvas image/landmark alignment, stalled-frame
status, reflected calibration bounds, late-result rejection, orderly native
cleanup and display rotation. `app/build/reports/testing-tools/mirror-render.png`
is a synthetic render test artifact, not a physical-camera screenshot.

Physical-device acceptance remains necessary:

1. Start capture in READY; enable the mirror with no hand visible. Verify a
   moving, correctly colored camera image appears even without recognized hands.
2. Move each hand through all four image corners; verify one horizontal mirror,
   correct rotation, and that landmarks remain attached to the fingers. Cross
   hands and check that the green selected hand follows ownership.
3. Expand the mirror; change reach bounds and verify the white box follows the
   active hand/orientation profile. Aim with 8 and pinch with 4+12. Test tap,
   hold, drag and release after arming control explicitly.
4. Rotate portrait → landscape → portrait and through 180 degrees. Check image,
   landmarks, pointer axes, reach bounds, and reachable mirror controls.
5. Stop/start capture repeatedly, including during a pinch and model startup.
   Verify the old session cannot restore a pointer or interfere with the new one.
6. Interrupt the camera; verify the mirror warns about the stalled feed instead
   of showing frozen landmarks as live. Resume and verify recovery.
7. Record, export ZIP, and open several JPEGs alongside their corresponding
   frame landmarks. Start more than five sessions and verify earlier evidence
   remains. Check frame drops, image failures, inference time and storage usage.
8. Measure pointing error, stationary jitter, false activations, recovery,
   latency, battery and thermal load at several lighting conditions and user
   distances before changing filtering or gesture thresholds. A monocular hand
   scale/pinch ratio does not establish physical distance in centimetres.

Source contracts: [CameraX ImageProxy](https://developer.android.com/reference/androidx/camera/core/ImageProxy#getImage())
and [MediaPipe MediaImageContainer.close](https://github.com/google-ai-edge/mediapipe/blob/master/mediapipe/java/com/google/mediapipe/framework/image/MediaImageContainer.java).
