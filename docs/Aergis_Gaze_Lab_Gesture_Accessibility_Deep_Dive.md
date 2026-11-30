# Aergis Gaze Lab, Pointer Assist, Gesture Mapping, and Accessibility Deep Dive

**Repository:** `https://github.com/coderPSR-940402/Aergis_main`  
**Checkout:** `/home/ubuntu/Aergis_main`  
**Branch / commit reviewed:** `main` / `375b16a56d12307eb5552a355577740821787bca`  
**Working tree at review start:** clean  
**Review date:** 2026-11-30  
**Status:** recommendations only; no implementation or physical-device validation is claimed by this report.

## Executive conclusion

Aergis already has the right safety shape for an assistive-control product. Camera frames are bounded, pointer and gesture authority are separated, gesture commands require confirmation and re-arm, action epochs invalidate stale work, and `AirAccessibilityService` performs final dispatch checks. Those properties should be preserved rather than replaced.

The main accuracy limitation is more specific: gaze is not currently a full pointer estimator. `GazeAimAssist` only adds a slowly changing, edge-tapered offset when gaze is already within `0.15` normalized display units of the hand pointer, and caps the offset at `0.020` (`app/src/main/java/com/airgesture/control/gaze/GazeAimAssist.kt:27-75`). It cannot correct a systematic hand-pointer bias of more than a small local amount. The calibration model also fits four raw features with a five-term ordinary least-squares model, nine total samples, and only `0.0001` diagonal regularization (`GazeCalibration.kt:10-45`). It does not explicitly normalize head pose, face scale, roll, or camera/display geometry.

The highest-value plan is therefore: first add replayable measurement and a versioned, normalized, robust calibration model; then introduce confidence-weighted gaze/hand fusion that remains assist-only; then harden gesture ambiguity and expose the already registered poses through a guided mapping experience; finally complete the non-visual Gaze Lab state model and device accessibility test matrix. Every stage should be feature-gated and reversible. Gaze must never independently authorize taps, global actions, or accessibility gesture injection.

## What was inspected and what remains unknown

The deep dive covered the Gaze Lab activity and worker, calibration, capture policy, live signal, validation, aim assist, pointer filters and mapper, pointer calibration, pinch ownership, gesture registration and mapping, landmark recognition, gesture arbitration and transaction state, runtime epochs and telemetry, accessibility dispatch, Compose/shared UI semantics, and the relevant unit tests. The repository-wide audit also covered Gradle/build configuration, manifest/service metadata, CI/release tooling, diagnostics, persistence, and repository quality gates.

The current source and host tests are evidence of implementation intent and pure-logic behavior. They are not proof of camera delivery, MediaPipe performance, Android accessibility injection, display rotation, process death, thermal behavior, TalkBack behavior, or exact APK behavior. The sandbox has no configured Android SDK, so Android Gradle tests, lint, APK assembly, and connected-device tests remain blocked unless run in CI or on a supported device.

## Current end-to-end design

### Gaze Lab and calibration path

`GazeLabActivity` owns the optional on-device flow: permission and camera readiness, target display, sample capture, calibration, held-out validation, existing-calibration display, recovery, and reporting (`app/src/main/java/com/airgesture/control/gaze/GazeLabActivity.kt:41-459`). The worker in `GazeLab` downsamples frames, runs Face Landmarker in video mode, extracts four gaze/face features, and publishes live estimates only when the runtime context is safe. Face Landmarker supports video and live-stream operation, temporal smoothing when `numFaces=1`, confidence thresholds, blendshapes, and facial transformation matrices [4]. Those available outputs should be used to make the feature vector more invariant, not merely to tune the current thresholds.

`GazeCapturePolicy` and `LiveGazeSignal` deliberately reject unstable or stale observations. `LiveGazeSignal` requires a matching previous point within `0.055` display distance, accepts only newer timestamps, and expires estimates after `250 ms` (`LiveGazeSignal.kt:11-26`). This is appropriately conservative for action safety, but it may be too coarse for pointer assistance because it conflates stability with usefulness. Stability, confidence, freshness, and quality should become separate signals.

`GazeValidation` evaluates held-out targets and reports pixel-weighted error. That is the correct direction, but the validation set and pass thresholds should become device/display-aware and should report more than a single pass/fail result: median error, 90th-percentile error, edge error, horizontal/vertical bias, dropout rate, and latency.

### Pointer-assist path

The hand pointer remains the primary position source. `GazeAimAssist` receives a hand point, time, optional gaze point, hold state, and display scales. It applies a local offset only when hand motion is slow enough, the frame gap is at most `125 ms`, and gaze is within `0.15` normalized units. The offset is rate-limited at `.00010` per millisecond and capped at `.020`, then tapered near screen edges (`GazeAimAssist.kt:13-59,68-75`). This is safe and bounded, but it is not enough to make gaze an accuracy assistant when the hand pointer is consistently displaced.

The right evolution is not to replace the hand pointer with gaze. It is to compute a confidence-weighted correction field around the hand pointer, with a dead zone, hysteresis, velocity-aware gain, target acquisition mode, and hard bounds. The correction must be observable and must never create action authority.

### Gesture recognition and mapping path

The built-in MediaPipe gesture inventory is limited to the standard canned set. MediaPipe also supports a custom gesture classifier head, allowlists/denylists, score thresholds, up to two hands, and live-stream callbacks [5]. Aergis supplements this with landmark poses in `LandmarkGestureRecognizer`: OK, three/four fingers, shaka, pinky, L-shape, thumb-index-middle, horns, folded variants, and directional double-gun variants (`LandmarkGestureRecognizer.kt:23-72`). The classifier uses normalized-ish distances and joint-angle tests, but returns a fixed `.85` confidence for all recognized landmark poses (`:69-70`). That means mapping thresholds cannot distinguish a strong pose from a marginal pose.

`RegisteredGesture` already exposes 22 stable gesture IDs, including several with `AirAction.NONE` (`RegisteredGesture.kt:4-29`). `ActionMappingStore` persists bindings and rejects targets that are not user-mappable (`ActionMappingStore.kt:34-90`). `ActionMappingPicker` already has search, grouped action labels, tuning, and semantics (`ui/ActionMappingPicker.kt:24-177`). The missing product layer is discoverability: users should see every safe gesture, preview it, test it in a rehearsal mode, understand conflicts, and have a safe default of `NONE` for ambiguous or high-fatigue poses.

### Safety and accessibility-control path

`AirRuntime`, `GestureTransactionStateMachine`, `StaticPoseConfirmation`, ownership tracking, freshness policies, and `AirAccessibilityService` form a good fail-closed foundation. Commands require temporal confirmation, neutral re-arm, current epochs, and final dispatch checks. `AccessibilityService.dispatchGesture()` is the platform mechanism for bounded touch injection and requires the service to be configured with gesture capability [6]. Aergis should continue to treat the service as the final authority and keep gaze outside the authority path.

One inherited audit finding must remain a required fix before expanding action mapping: the gesture-only inference-failure path can leave a queued classifier action viable when pointer tracking is disabled. `GestureRecognitionEngine.resetTrackingState()` conditionally invalidates pending actions, while the final service gate does not require `visionReady` (`GestureRecognitionEngine.kt:278-286,1093-1100`; `AirAccessibilityService.kt:418-430`). Add an unconditional authority revocation on vision failure before adding more mapped global actions.

## Findings and recommendations

### GAZE-01 — Replace the current calibration fit with a versioned, normalized robust model

**Priority:** P1 high-value accuracy improvement. **Confidence:** strongly supported by code; exact improvement magnitude is unknown until replay/device data exists. **Effort:** M. **Dependencies:** replay fixture format and model-version persistence.

**Evidence and root cause.** The current model accepts nine samples, uses a five-term linear design matrix, adds only `0.0001` to non-intercept diagonals, and rejects based on maximum training residual (`GazeCalibration.kt:10-45`). Raw eye-relative and face-center features can change when the user moves closer, tilts, rolls, or changes the camera-to-face relationship. A model that fits the calibration points can still extrapolate poorly between points or become ill-conditioned when features are correlated.

**Implementation.**

1. Introduce `GazeFeatureVector` in `gaze/` with explicit fields for left/right eye-relative coordinates, normalized face center, inter-eye distance or face width, roll, yaw/pitch proxies, and feature-quality flags. Prefer the facial transformation matrix and blendshape/landmark-derived geometry when available. Normalize coordinates relative to a stable face frame, and reject samples with insufficient face size, excessive roll/yaw, blink/occlusion, or face-boundary clipping.
2. Add `GazeCalibrationModelVersion` and persist version, display identity/geometry, orientation, front-camera mirror convention, feature schema, and quality summary alongside the model. An old model must be treated as incompatible rather than silently interpreted with new features.
3. Implement ridge regression with a configurable lambda selected from a small bounded candidate set using leave-one-target-out validation. Keep the intercept unregularized. Add a robust loss or iterative reweighting stage so one bad sample cannot pull the fit. Do not call the fit successful solely because training residual is low.
4. Keep a simple linear model as a fallback. The model selector should prefer the robust/ridge candidate only when held-out error and coverage diagnostics improve; otherwise save the baseline model or require recalibration.
5. Clamp output to display bounds only after confidence and support checks. Out-of-support estimates must be unavailable, not silently projected to a plausible-looking point.

**Safety/accessibility.** This changes estimation only. It must not alter `AirRuntime.actionEpoch`, gesture ownership, or accessibility dispatch. The UI should explain that calibration quality is insufficient and offer retry, larger targets, or hand-pointer-only mode. The model must remain local and must not persist camera frames by default.

**Acceptance and telemetry.** Add deterministic tests for collinear features, NaN/Infinity, out-of-support estimates, single-point corruption, feature scaling, model-version mismatch, and orientation mismatch. On replay fixtures, record median, p90, worst-target, edge-vs-center, x/y bias, fit condition proxy, accepted/rejected sample count, and output availability. The model is accepted only if its held-out p90 and edge error beat the baseline on the fixture set without increasing false availability.

**Rollback.** Keep the current five-term model as `v1`. A feature flag or persisted model version selects `v1` versus `v2`; deleting an incompatible `v2` model falls back to recalibration or `v1` without changing mappings.

### GAZE-02 — Capture multiple quality-weighted samples per target

**Priority:** P1. **Effort:** M. **Dependencies:** GAZE-01’s quality vector.

**Evidence and root cause.** The Lab uses a fixed nine-target grid and captures one effective sample per target. Nine-point calibration is a useful coverage pattern, but one contaminated exposure can influence an entire fit. `GazeCapturePolicy` already has freshness/stability logic; it should aggregate rather than immediately commit a single exposure.

**Implementation.** Replace “one target equals one sample” with a short capture window, for example 8–15 accepted frames per target. Compute a robust center for each feature and target coordinate, such as a weighted median or trimmed mean. Weight samples using face size, landmark presence, tracking confidence, eye symmetry, motion stability, and timestamp freshness. Show a progress indicator and a quality reason when a sample is rejected. Keep capture duration bounded so the accessibility burden remains predictable.

Use a target layout that covers center, edges, and corners while avoiding system gesture insets when the display has them. Preserve the current nine-point flow as the minimum, but allow an optional dense mode for users who fail validation or whose calibration quality is poor.

**Acceptance.** Tests must show that a single injected outlier has limited influence, that all targets receive coverage, that a target cannot complete without a minimum number of quality-weighted frames, and that cancellation leaves no partial saved model. Telemetry should include capture duration, accepted frame count, rejection reasons, and per-target dispersion.

**Rollback.** A capture-mode setting can retain the current one-sample path for `v1` models. A failed multi-sample capture must never overwrite the last known-good model.

### GAZE-03 — Separate confidence, stability, freshness, and availability

**Priority:** P1. **Effort:** S/M. **Dependencies:** GAZE-01 and replay instrumentation.

**Evidence and root cause.** `LiveGazeSignal` currently reduces the live decision to a previous point, a temporal gap, a spatial difference threshold, and a 250 ms expiry (`LiveGazeSignal.kt:11-26`). That is safe but does not tell the fusion layer whether the estimate is stable because the face is high quality or merely unchanged because the model is stale.

**Implementation.** Replace the single nullable point with a `GazeEstimate` containing point, captured time, source frame time, model confidence, face-quality score, motion/stability score, support distance from calibration samples, and a rejection reason. `LiveGazeSignal` should maintain separate gates: freshness, temporal continuity, face quality, output support, and motion stability. The fusion layer can then use a high-quality fresh estimate for correction, a lower-quality estimate for visualization only, and no estimate for action-related decisions.

Tune thresholds from replay traces instead of changing `.055`, `250 ms`, or `.320 s` by intuition. CameraX recommends keeping only the latest frame for high-latency analysis and closing every `ImageProxy`; this supports measuring currentness and dropped work rather than trying to process stale queues [3].

**Acceptance.** Add tests for delayed callbacks, timestamp regressions, face loss, rapid saccade-like changes, stationary stale output, and recovery. Record age at fusion, consecutive stable frames, dropout duration, rejection reason, and display distance.

**Rollback.** Continue publishing the old nullable estimate through an adapter when the new signal is disabled.

### GAZE-04 — Upgrade gaze-to-hand fusion from local nudge to bounded correction

**Priority:** P1. **Effort:** L. **Dependencies:** GAZE-01 through GAZE-03 and pointer trace fixtures.

**Evidence and root cause.** `GazeAimAssist` only acts when gaze is already within `0.15` of hand, caps the offset at `0.020`, requires hand speed below `.0004/ms`, and moves the offset at `.00010/ms` (`GazeAimAssist.kt:27-47,68-75`). This prevents sudden jumps, but it also prevents correction of systematic hand error. The class has no target-acquisition state, no confidence gain, no hysteresis, no trace-level latency budget, and no measurement of its contribution.

**Implementation.** Create a pure `GazeHandFusion` component rather than adding more policy to `GazeAimAssist`.

- Maintain a hand pointer state and a gaze estimate in the same display coordinate space.
- Compute a confidence-weighted correction toward gaze only inside a configurable capture radius. The capture radius can be larger than the current local radius when gaze quality is high, but correction gain must approach zero when gaze quality, freshness, or face support falls.
- Add hysteresis: enter assist only after several consistent estimates and leave it after a bounded dropout or disagreement interval. Do not chase every eye movement.
- Use velocity-aware gain. During fast hand movement, reduce correction or hold the last correction; near a deliberate slow movement or dwell-like hand pause, allow more correction.
- Add an optional “precision acquisition” mode activated by a safe user-mapped hold or explicit UI setting. In that mode the gaze target can pull the hand pointer more strongly, but it still cannot dispatch an action.
- Preserve edge reachability and add a target-area exclusion/inset policy so the assist cannot trap the pointer against display edges.
- Publish raw hand, gaze, fused pointer, confidence, correction vector, and reason-for-disabled fields to runtime telemetry.

Do not use gaze as a second independent click trigger. A click remains owned by the hand/pinch or an explicitly confirmed mapped gesture, and the final action gate must continue to check epoch, freshness, foreground safety, and current target.

**Acceptance.** Build a replay test with known hand trajectories and gaze targets. Compare hand-only, current nudge, and fusion candidates using endpoint error, time-to-target, overshoot, path efficiency, correction magnitude, and unavailable-estimate behavior. Require that disabling gaze produces the hand-only trajectory exactly. Require that a stale or low-quality gaze signal never causes a pointer jump beyond the configured per-frame bound.

**Rollback.** Keep the existing `GazeAimAssist` behind the fusion feature flag. Persist the flag separately from calibration so users can turn assist off without losing calibration.

### GAZE-05 — Add adaptive recalibration and diagnostics without surprise behavior

**Priority:** P2. **Effort:** M. **Dependencies:** model version, validation metrics, telemetry.

**Evidence and root cause.** Current validation is a one-time held-out exercise. A user can change seating distance, orientation, lighting, glasses, or device position after calibration. Face Landmarker exposes tracking and transformation information that can identify context drift [4], but the app does not yet turn drift into a controlled recalibration decision.

**Implementation.** Detect drift from sustained increases in residual proxy, face scale/pose leaving the calibration envelope, orientation/display changes, and repeated out-of-support estimates. Do not recalibrate silently. Show “Calibration may need attention,” offer a short center-plus-edge recalibration, and allow the user to continue with hand-only pointer mode. Keep the last known-good profile until the replacement passes validation.

**Acceptance.** Simulate drift and verify that the app warns after a bounded hysteresis interval, never overwrites a good profile with a failed attempt, and returns to normal after successful validation. Telemetry should record drift cause and user choice.

**Rollback.** Disable drift warnings while preserving manual recalibration.

### POINTER-01 — Measure end-to-end latency and jitter before tuning thresholds

**Priority:** P1 measurement prerequisite. **Effort:** M. **Dependencies:** none.

**Implementation.** Add monotonic timestamps at camera acquisition, frame admission, model start/end, gaze result publication, hand result publication, fusion, pointer overlay submission, dispatch request, and dispatch completion/rejection. Use one time domain for latency calculations and retain source-time metadata separately. Add a bounded ring buffer and export aggregate metrics rather than raw frames by default.

Measure camera-to-pointer latency, gaze-result age at fusion, hand-result age, dropped-frame rate, pointer update cadence, correction-vector jitter, and action rejection reasons. CameraX specifically recommends fast analysis and `STRATEGY_KEEP_ONLY_LATEST` for high-latency analyzers so currentness is favored over stale work [3]. The app should verify that its observed behavior matches that design.

**Acceptance.** Replay tests must remain deterministic. Device tests should report median/p90/p99 latency, dropped frames, thermal mode, resolution, delegate, and battery/CPU context. No threshold should be declared “optimal” until a baseline is collected across at least a low-end, mid-range, and high-end supported device.

**Rollback.** Telemetry is ring-buffered, opt-in for detailed export, and can be disabled without affecting control.

### POINTER-02 — Add explicit performance modes

**Priority:** P2. **Effort:** M. **Dependencies:** POINTER-01.

Add `QualityMode` or `PerformanceMode` with conservative defaults: battery, balanced, and precision. Mode selection may alter gaze downsample size, inference cadence, delegate, smoothing, and diagnostic detail, but must not weaken safety freshness limits. Show current mode and “gaze unavailable/hand-only” state in the UI. A mode change must clear stale model outputs and advance the relevant epoch.

Acceptance must verify mode transitions during active control, no stale output crossing the transition, and no unbounded queues. Rollback is a single default mode.

### GESTURE-01 — Make landmark-pose recognition confidence-bearing and ambiguity-aware

**Priority:** P1 after RT-001. **Effort:** M/L. **Dependencies:** replay fixtures and pointer/gesture ownership rules.

**Evidence and root cause.** `LandmarkGestureRecognizer` uses fixed geometric thresholds and emits `.85f` for every recognized landmark pose (`LandmarkGestureRecognizer.kt:23-72`). It returns null for many ambiguous bends, which is good, but the fixed score prevents per-pose tuning and makes mapping confidence misleading.

**Implementation.** Normalize landmarks into a wrist-centered, palm-scale coordinate frame and include depth where reliable. Derive a feature vector of joint cosines, finger extension ratios, fingertip distances, palm orientation, and temporal deltas. For each pose, compute a bounded score from margins to the decision boundaries, quality of required joints, and temporal consistency. Return top candidate, runner-up, margin, and ambiguity reason. Reject when the top-two margin is too small or when required landmarks are unstable.

Do not map every mathematically recognizable pose by default. Mark poses as `safeStatic`, `pointerConflict`, `highFatigue`, or `experimental`. Directional double-gun poses should remain unavailable while ownership is ambiguous. Add minimum neutral re-arm after a pose disappears, consistent with `GestureTransactionStateMachine` and `StaticPoseConfirmation`.

**Acceptance.** Add boundary tests around every geometric threshold, synthetic scale/translation/rotation perturbation tests, missing-landmark tests, two-hand ambiguity tests, and temporal jitter tests. Report per-pose confusion, rejection, top-two margin, confirmation latency, and accidental activation rate in a controlled replay set.

**Rollback.** Keep the current boolean recognizer as a selectable recognizer version. Existing saved gesture IDs remain stable.

### GESTURE-02 — Add temporal gesture sequences, but keep them separate from pointer ownership

**Priority:** P2. **Effort:** M. **Dependencies:** GESTURE-01 and RT-001.

Static poses alone cannot safely express all desired controls. Add bounded sequences such as “open palm then pinch,” “thumb down then hold,” or a deliberate two-step confirmation for dangerous global actions. Implement a pure `GestureSequenceRecognizer` with maximum sequence duration, neutral reset, hand ownership, and explicit cancellation. Never let a sequence consume pointer pinch events unless the pointer channel has explicitly yielded ownership.

Use sequences for low-frequency, reversible actions first: mode toggle, calibration start, next/previous item, or opening the in-app control panel. Require a second confirmation or physical/accessibility fallback for lock screen, screenshot, global navigation, and similar actions.

Acceptance covers partial sequence timeout, interruption, hand loss, app foreground change, vision failure, and duplicate suppression. Rollback disables sequences while leaving static mappings intact.

### GESTURE-03 — Expose all registered gestures through a guided, safe mapping UI

**Priority:** P1 product improvement. **Effort:** M. **Dependencies:** GESTURE-01 confidence model and RT-001.

**Evidence and root cause.** `RegisteredGesture` already contains unassigned gestures such as `THUMB_DOWN`, `I_LOVE_YOU`, `OK`, `SHAKA`, `PINKY_ONLY`, `L_SHAPE`, folded variants, and directional poses (`RegisteredGesture.kt:10-26`). `ActionMappingPicker` can map user-mappable actions, but users need to understand what the gesture looks like and whether it conflicts with pointer control.

**Implementation.** Add a gesture catalog screen or expand `ActionMappingPicker` with:

- localized gesture name, short description, simple preview illustration, and “try now” rehearsal;
- current mapping, confidence threshold, hold/volume/scroll tuning, and conflict badge;
- a per-gesture safety classification and recommended actions;
- a live evidence indicator showing recognized, ambiguous, unavailable, or pointer-owned;
- a test action that never dispatches a real system action until the user explicitly exits rehearsal mode;
- a one-tap reset to safe defaults and an “unmap all experimental gestures” recovery path.

Keep `NONE` as the default for currently unassigned poses. Do not offer unsafe targets when a pose is pointer-conflicting or when the current service state cannot safely validate it.

**Acceptance.** Every `RegisteredGesture` appears exactly once, mappings round-trip through `ActionMappingStore`, forbidden actions normalize safely, rehearsal never reaches `AirAccessibilityService`, and TalkBack can identify gesture, mapping, threshold, conflict, and test state. Add a migration test for existing preference keys.

**Rollback.** The existing picker remains available behind a UI flag; persisted mappings are backward-compatible because stable gesture IDs do not change.

### GESTURE-04 — Consider user-trained gestures only as bounded local prototypes

**Priority:** P3 / optional. **Effort:** L. **Dependencies:** all preceding gesture safety work.

A user-trained layer could recognize a small number of custom poses from locally stored landmark features, but it should not be the first way to add mappings. If implemented, cap the number of classes, require positive and negative examples, use a local lightweight classifier, show confusion and rejection quality, and prohibit direct mapping to dangerous global actions until the gesture passes a rehearsal period. Store normalized landmarks or embeddings rather than camera frames, with explicit deletion.

Acceptance requires cross-session replay, user-specific false activation testing, model-version migration, and a guaranteed `NONE` result below the confidence/margin threshold. Rollback is deletion of the custom model and return to built-in/landmark gestures.

## Accessibility and easier on-device control

### ACCESS-01 — Make the Gaze Lab a complete semantic state machine

**Priority:** P1. **Effort:** M. **Dependencies:** none.

`GazeLabActivity` now exposes a canvas description and state descriptions (`GazeLabActivity.kt:172-231`), which is an improvement over a visual-only canvas, but the semantics need to represent the whole task state without announcement flooding. Android guidance recommends useful unique labels, explicit semantics for custom components, and clear state/role information [1]. Compose provides semantics, custom actions, traversal ordering, scalable content, and accessibility checks for this purpose [2].

Create a single `GazeLabUiState` containing phase (`permission`, `starting`, `waiting`, `capturing`, `calibrating`, `validating`, `complete`, `failed`, `paused`), target index/label, accepted/rejected count, sample quality, estimate availability, validation result, recovery action, and whether an existing model is active. Derive visual text, `contentDescription`, `stateDescription`, and custom actions from that state rather than duplicating branches.

Expose custom actions such as “capture target,” “retry target,” “restart calibration,” “use existing calibration,” “copy report,” and “open camera settings” only when valid. Announce phase changes and validation results, not every live estimate. Provide a stable traversal order: title, status, target instruction, quality/result, primary action, secondary recovery actions, report. Use `clearAndSetSemantics` where the canvas drawing would otherwise create noisy or meaningless descendants.

Acceptance uses Compose semantics tests for every phase/error branch, TalkBack manual testing, large font and display-size testing, Switch Access group navigation, and at least one non-visual complete calibration path. Android’s accessibility guidance also emphasizes descriptive labels and unique collection items, so target rows and action lists must not reuse ambiguous labels [1].

Rollback is UI-only: retain the existing visual flow while disabling the new custom action set.

### ACCESS-02 — Improve mapping, rehearsal, and recovery for one-handed and non-visual use

Add a persistent “safe control” surface with pause/stop, hand-only mode, gaze-assist toggle, recalibrate, and reset mappings. These controls must be reachable from the app UI without requiring an active camera or gesture recognition. Add a clear physical/device recovery path in the onboarding copy: how to pause the service, disable the accessibility service, and return to the app.

For `ActionMappingPicker`, use full-width rows with at least 48dp touch targets, concise unique labels, visible current mapping and state, and a dedicated test/rehearsal action. Keep dangerous actions behind an additional confirmation and show the exact action name. Add large-text and contrast checks; do not rely on color alone for confidence or conflict state.

### ACCESS-03 — Treat the accessibility service as a focus-respecting navigator, not only a touch injector

Aergis already supports accessibility nodes, scrolling, global actions, and bounded synthetic touch. Expand the easier-control mode with semantic navigation actions (`NEXT_ITEM`, `PREVIOUS_ITEM`, `SELECT_ITEM`, `FOCUS_NEXT`, `FOCUS_PREVIOUS`, `ACTIVATE_FOCUSED`) before adding more coordinate-dependent gestures. Prefer node actions when a node is available, and use coordinate injection only for bounded fallback. Android exposes both node navigation and `dispatchGesture`; the service capability and final policy checks must remain explicit [6].

Acceptance should cover TalkBack on/off, Switch Access, focus changes, modal dialogs, scrollable containers, foreground-app changes, and services that do not expose a usable node tree. Rollback leaves the existing pointer path unchanged.

### ACCESS-04 — Add the missing rendered and device validation matrix

The inherited audit confirmed that Gaze Lab negative/recovery branches lack complete rendered UI coverage and that physical camera/accessibility behavior is unverified. Add tests for permission denial, no face, face loss, camera interruption, timeout, pause/resume, display change, rotation, invalid calibration, held-out validation failure, existing calibration, copy/share failure, process death, and service disable/re-enable.

The device matrix should include TalkBack, Switch Access, large font/display size, portrait/landscape, front-camera mirroring, low light, glasses, seated-distance changes, low-end and high-end devices, thermal throttling, background/foreground transitions, and Android API levels represented by `minSdk=26` through the supported target. This is a validation requirement, not an assumption that the sandbox can execute it.

## Testing and observability plan

### Deterministic gaze fixtures

Add a fixture format under `app/src/test/resources/gaze/` containing timestamped feature vectors, hand pointer points, display geometry, face-quality metadata, expected targets, and optional action/focus events. Do not include raw camera frames unless a privacy-reviewed fixture is required. Add tests for:

- ridge versus current least-squares fits;
- robust weighting under one or more outliers;
- normalization under scale, translation, roll, and display orientation changes;
- support-envelope rejection;
- calibration version mismatch;
- signal freshness and delayed callbacks;
- fusion gain, dead zone, hysteresis, edge taper, and maximum per-frame movement;
- exact hand-only behavior when gaze is disabled.

### Gesture fixtures

Add normalized landmark traces for each registered pose, near-boundary poses, ambiguous poses, missing landmarks, two-hand ownership conflicts, and temporal transitions. Assert candidate score, runner-up margin, rejection reason, confirmation time, neutral re-arm, and mapped action occurrence count. Add property-style perturbations for scale, translation, small in-plane rotation, and noise.

### UI and accessibility fixtures

Test the semantic tree rather than only screenshots. Every Gaze Lab phase should expose a stable status, target, progress, action availability, and recovery option. Verify that live updates do not move accessibility focus unexpectedly. Run Android accessibility checks where available, then manual TalkBack and Switch Access on a device.

### Telemetry contract

Use bounded, privacy-minimized telemetry fields:

- `calibrationModelVersion`, display/orientation profile, target count;
- accepted/rejected samples and rejection reasons;
- face-quality, support distance, fit residual summary, median/p90/p99 validation error;
- gaze age at fusion, stable-frame count, dropout duration;
- raw hand, gaze, fused pointer coordinates only in opt-in diagnostic replay, not general logs;
- assist enabled/disabled reason and correction magnitude;
- camera-to-model, model-to-publish, publish-to-fusion, fusion-to-overlay, and dispatch latencies;
- dropped frames, stale frames, thermal/performance mode;
- gesture candidate, confidence, runner-up margin, ambiguity reason, owner, confirmation, and dispatch outcome.

Counters and reasons are more useful than a single “gaze failed” status. Keep retention bounded and provide deletion controls consistent with the prior audit’s diagnostic-retention finding.

## Dependency-ordered implementation roadmap

### Required safety and measurement gate

1. Fix unconditional action-authority revocation on vision failure in `AirRuntime`, `GestureRecognitionEngine`, and `AirAccessibilityService`. Add the pointer-disabled queued-action regression. This is the inherited P1 safety defect and must precede new mappings.
2. Add latency/jitter/rejection telemetry and deterministic trace schemas without changing behavior.
3. Complete Gaze Lab string resources and semantic state tests while the UI state is still relatively isolated.

### Gaze accuracy release slice

4. Add normalized `GazeFeatureVector`, model versioning, robust/ridge candidate fitting, and multi-sample capture. Keep the old model as a fallback.
5. Split live gaze quality into freshness, stability, confidence, support, and availability.
6. Implement replay comparison for hand-only, existing nudge, and new bounded fusion. Only enable the new fusion after it beats the baseline on replay and passes device acceptance.
7. Add adaptive recalibration warnings and a short recovery flow.

### Gesture mapping release slice

8. Add score/margin/reason output to landmark recognition and temporal ambiguity rejection.
9. Add gesture catalog, previews, rehearsal mode, safe defaults, conflict labels, and mapping migration tests.
10. Add low-risk gesture sequences and node-first accessibility navigation. Defer user-trained gestures until the built-in pose layer has measured confusion and fatigue.

### Device proof gate

11. Run Android unit/UI tests, lint, debug/release builds, exact-APK checks, and CI security/release gates.
12. Run the physical matrix for camera, gaze, gesture ownership, accessibility injection, TalkBack, Switch Access, rotation, process death, thermal throttling, low storage, and recovery. Record measured baselines before changing thresholds.
13. Promote features gradually with flags: model version, fusion version, landmark recognizer version, sequence mappings, and performance mode. Roll back a single flag rather than reverting unrelated UI or persistence work.

## Prioritized recommendation register

| Priority | ID | Affected paths | Effort | Acceptance evidence | Rollback |
|---|---|---|---|---|---|
| P1 required | RT-001 | `GestureRecognitionEngine.kt`, `AirRuntime.kt`, `AirAccessibilityService.kt` | S/M | Queued gesture action cannot execute after forced vision failure with pointer off; recovery needs a fresh frame | Revert safety slice; retain existing action mappings |
| P1 | GAZE-01 | `gaze/GazeCalibration.kt`, `GazeLab.kt`, persistence/profile classes | M | Robust/ridge candidate improves held-out p90/edge error on replay without false availability | Select model v1 |
| P1 | GAZE-02 | `GazeLabActivity.kt`, `GazeCapturePolicy.kt`, `GazeCalibration.kt` | M | Outlier resistance, per-target dispersion and bounded capture time | Use one-sample v1 capture |
| P1 | GAZE-03 | `LiveGazeSignal.kt`, `GazeLab.kt`, new estimate type | S/M | Delayed/stale/low-quality estimates are rejected with reason telemetry | Adapter to old nullable signal |
| P1 | GAZE-04 | `GazeAimAssist.kt`, new `GazeHandFusion.kt`, pointer pipeline | L | Fusion reduces endpoint error without jumps; gaze off equals hand-only exactly | Existing local nudge |
| P1 | GESTURE-03 | `RegisteredGesture.kt`, `ActionMappingStore.kt`, `ActionMappingPicker.kt` | M | All registered gestures discoverable; rehearsal cannot dispatch | Existing picker |
| P1 | ACCESS-01 | `GazeLabActivity.kt`, shared Compose components/resources | M | Semantics matrix, TalkBack, Switch Access, large text pass | Existing visual descriptions |
| P1 | POINTER-01 | runtime telemetry and replay tools | M | Measured latency/jitter/dropout baselines on fixtures/devices | Disable detailed telemetry |
| P2 | GAZE-05 | gaze persistence/UI | M | Drift warning is hysteretic and never overwrites good model | Manual recalibration only |
| P2 | POINTER-02 | `GazeLab.kt`, `GestureRecognitionEngine.kt`, settings UI | M | Mode changes clear stale outputs and remain within freshness limits | Balanced default |
| P2 | GESTURE-01 | `LandmarkGestureRecognizer.kt`, engine/tests | M/L | Margins and ambiguity rejection reduce false positives in traces | Current recognizer version |
| P2 | GESTURE-02 | transaction/ownership classes | M | Sequence timeout/interruption/neutral rearm tests pass | Disable sequences |
| P2 | ACCESS-02/03/04 | mapping UI, service navigation, device/UI tests | M | One-handed/non-visual setup and recovery pass on device | Existing controls |
| P3 | GESTURE-04 | new local custom classifier layer | L | Bounded classes, local storage, negative examples, safe `NONE` | Delete custom model |

## Validation status and limitations

| Check | Result | Evidence / limitation |
|---|---|---|
| Repository identity, branch, SHA, clean status | PASS | `git status --short --branch`; `git log -1`; reviewed `main` at `375b16a` |
| Relevant source inspection | PASS | Gaze, pointer, gesture, accessibility, UI, runtime, persistence, tests, manifest, and build configuration inspected |
| External documentation verification | PASS | Android accessibility/Compose, CameraX, MediaPipe Face Landmarker/Gesture Recognizer, and AccessibilityService sources cited below |
| Android Gradle unit tests | BLOCKED | Sandbox lacks configured Android SDK / `ANDROID_HOME` / `local.properties`; no new code was implemented here |
| Android lint and APK build | NOT RUN | Requires Android SDK and build environment |
| Connected-device camera/MediaPipe tests | BLOCKED | No supported connected Android device |
| TalkBack/Switch Access/manual accessibility | BLOCKED | Requires Android device/emulator with assistive technologies |
| Thermal, rotation, process-death, exact accessibility injection | BLOCKED | Device-only behavior remains unverified |
| Accuracy improvement magnitude | UNKNOWN | Recommendations require replay fixtures and device baselines; no unsupported percentage improvement is claimed |

## Immediate next actions

1. Implement and test RT-001 before adding any new action mapping.
2. Add trace timestamps and fixture schemas, then collect hand-only and current-gaze-assist baselines.
3. Implement versioned normalized robust calibration behind a flag, with multi-sample capture and held-out diagnostics.
4. Implement bounded gaze/hand fusion and prove that gaze-disabled behavior is bit-for-bit hand-only at the pure-logic level.
5. Run the full Android and physical-device validation matrix before enabling new fusion or experimental gestures by default.

## References

[1]: https://developer.android.com/guide/topics/ui/accessibility/principles "Principles for improving app accessibility"
[2]: https://developer.android.com/develop/ui/compose/accessibility "Accessibility in Jetpack Compose"
[3]: https://developer.android.com/media/camera/camerax/analyze "Analyze image streams with CameraX"
[4]: https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker/android "Face Landmarker task guide for Android"
[5]: https://ai.google.dev/edge/mediapipe/solutions/vision/gesture_recognizer/android "Gesture Recognizer task guide for Android"
[6]: https://developer.android.com/reference/android/accessibilityservice/AccessibilityService "Android AccessibilityService reference"
