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
  that pickup into a release tap. The ordinary delivery limit remains 250 ms.
  Hold to drag can use one additional decision frame under the conditions below.
* [Android touch slop](https://developer.android.com/develop/ui/views/touch-and-input/gestures/movement)
  accounts for incidental movement. Camera refits can also move the estimated
  fingertip while the user holds still. Keep the existing frozen target and
  8 dp agreement tolerance. Movement alone supplies no drag evidence.
  Compare the contact anchor and current cursor with one applied overlay
  position and carry those exact pixels and cancellation generation into dispatch.
* Invalid contact depth now drops a pending action in either mode. Explicitly
  mapped drag poses, pointer filters, calibration and tracking confidence
  thresholds retain their existing behavior. If drag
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

## Irregular camera intervals

At `e66dba4`, a contact confirmed at 0 ms could remain tight at 124 ms
and go unseen until 324 ms. The detector waited for 125 ms of hold evidence
and then expired the action before it could inspect the decisive sample.

The previous frame must show tight contact continuously since confirmation,
a verified target and Hold to drag enabled. It must be a separate observation
before pickup qualifies. The next frame must arrive within 200 ms and show
either explicit opening or a qualifying hold. The target must still pass both
hotspot checks on that frame. The latest possible decision is 124 + 200 = 324 ms
after confirmation. A late decision cannot wait for the overlay or retry.
The native dispatch deadline, tracking gates and ordinary tap timeout are unchanged.
An invalid depth sample resets contact and cannot count as release.

### Comparison

`PinchTapDeliveryTest.irregularCadenceDeliversExactlyOneCorrectAction` uses
Java Random seed 253 and 10,000 sequences per interval range (16–100, 16–125
and 16–200 ms). Each starts open 100 ms before confirmation. Trials alternate
between 350 ms holds and 125 ms taps with a ready target.

| Candidate | Misses | Wrong or duplicate actions | Other checks |
| --- | ---: | ---: | --- |
| Previous branch tip | 1,172 | 0 | All misses occurred in the widest range |
| 50 ms hold | 0 | 11,561 | Failed the fixed-cadence tap test |
| 325 ms general timeout | 0 | 0 | Failed two pending-action expiry tests |
| One verified decision frame | 0 | 0 | Preserves both expiry tests |

A separate local sweep covered every prior observation at 1–124 ms and every
next gap up to 350 ms that crossed the 250 ms timeout. It varied target
availability on both frames and used open, tight and ambiguous positions.
Of 241,800 cases, 5,550 delivered the expected action and 236,250 rejected it.
None replayed on a subsequent open frame.

The values are engineering choices. Irregular cadence can still miss the deadline,
and a slow tap held past the threshold can still drag. Before rollout, record
the exact APK hash, device and frame intervals. In a harmless grid, repeat center
and edge taps, slow taps, adjacent targets and deliberate drags with each anchor
and both setting states. Include hand loss, occlusion, low light and disarm
during pickup. Compare wrong-target, missed, duplicate and false-drag counts,
pickup latency and release position against the same device on the build
reference. A synthetic sweep cannot establish those rates.
