# Pinch timing and target accuracy

Reviewed against `baseline-successful-apk` and main at `be8513b`. The evidence
ledger separately records the owner's device acceptance at CI #50. The changes
here require new physical verification.

## Findings and decisions

* Hold to drag used to send a continued Android stroke on the first confirmed
  contact. Even a quick tap could show Precision drag, and a refit could move the
  stroke before release. Android's [continued strokes](https://developer.android.com/reference/android/accessibilityservice/GestureDescription.StrokeDescription)
  keep the pointer down. [Dispatching another gesture](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#dispatchGesture(android.accessibilityservice.GestureDescription,%20android.accessibilityservice.AccessibilityService.GestureResultCallback,%20android.os.Handler))
  can cancel input already in progress. Decide before sending any native stroke.
* The contact detector deliberately stays latched through uncertain distances.
  That prevents repeat clicks. Pickup needs additional evidence. With Hold to
  drag enabled, require 125 ms of observed tight contact after confirmation.
  Restart that timer on a sample gap over 200 ms, a projected distance in the
  hysteresis band or a depth veto. An open sample can deliver a previously
  confirmed short tap. Once pickup qualifies, losing the target cannot turn
  that pickup into a release tap. The existing 250 ms delivery limit still applies.
* [Android touch slop](https://developer.android.com/develop/ui/views/touch-and-input/gestures/movement)
  accounts for incidental movement. Camera refits can also move the estimated
  fingertip while the user holds still. Keep the existing frozen target and
  8 dp agreement tolerance. Movement alone supplies no drag evidence.
  Compare the contact anchor and current cursor with one applied overlay
  position and carry those exact pixels and cancellation generation into dispatch.
* Default pinch taps, explicitly mapped drag poses, pointer filters, calibration
  and tracking confidence thresholds retain their existing behavior. If drag
  feedback occurs with Hold to drag disabled, check the assigned pose and
  action origin in the recording before tuning recognition thresholds.

## Stress checks and limits

A 160 ms prototype missed the 250 ms deadline at 34 fixed sample intervals
between 16 and 200 ms. For example, a 140 ms camera interval would next give
evidence at 280 ms. Halving the budget covers all 185 fixed intervals.
`PinchTapDeliveryTest` exercises each with a quick release and a sustained hold.
It also covers depth changes, contact noise, stalls and an unavailable target.
The blocked pickup test reproduced a release tap before the second revision.
`CalibrationEngineIntegrationTest` exercises pickup, movement and drop in both
anchor modes and a quick release with a shifted hand. The accessibility tests
move the overlay between validation and native dispatch.

An additional local stress run used Java Random seed 253 and 10,000 sequences
per range. Each began open 100 ms before confirmation, then alternated between
125 ms and 350 ms contact durations across trials, with a ready target and
uniform integer frame intervals. Intervals of 16–100 and 16–125 ms produced
no misses. At 16–200 ms, 1,172 sequences expired without an action. No range
produced a duplicate or the opposite action. This deliberately extreme case
exposes the cost of retaining the existing freshness limit.

The values are engineering choices. Irregular cadence can still miss the deadline,
and a slow tap held past the threshold can still drag. Before rollout, record
the exact APK hash, device and frame intervals. In a harmless grid, repeat center
and edge taps, slow taps, adjacent targets and deliberate drags with each anchor
and both setting states. Include hand loss, occlusion, low light and disarm
during pickup. Compare wrong-target, missed, duplicate and false-drag counts,
pickup latency and release position against the same device on the build
reference. A synthetic sweep cannot establish those rates.
