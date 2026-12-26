# Development Status

_Last reviewed 2026-12-25. Resolve the build reference again before testing._

## December build and Galaxy A54 comparison procedure

On December 25, main and baseline-successful-apk matched [CI #541](https://github.com/coderPSR-940402/Aergis_main/actions/runs/50885124502)
at `6258b18`. This includes #123 (pinch intent), #122 (subpixel tracking)
and #130 (exposure ordering and pointer timing). See the [ledger](docs/EVIDENCE_LEDGER.md).
CI #50 remains the historical device reference with unknown installed checksum.

1. Save existing recordings first. Record the candidate's source SHA, run URL,
   version code and debug APK SHA-256 from the artifact. Verify the APK before
   installation with `sha256sum app-debug.apk` in Termux using its actual filename.
   Never use the archive digest as the APK digest.
2. Test the older preview first to avoid a downgrade. Keep lighting, phone mount,
   distance, orientation, pointer mode and starting temperature consistent.
   Use a practice target. Avoid private screens while recording.
3. Warm up for 30 seconds. Compare one minute each with mirror and recording
   off, mirror only, then recording on. Note analyzer, inference, accepted pointer
   and cursor rates where available. Keep missing measurements unknown.
4. Hold still, trace to every edge, reverse direction, obscure the hand, then
   bring it back. Try 20 labelled quick taps, five sustained contacts and five
   drags with Hold to drag enabled. Record misses, duplicates, wrong targets,
   unintended taps and stuck drags separately. Check target response directly.
5. Repeat after rotation, pause/resume and ten minutes of continuous use.
   Stop if input fires after disarming or tracking loss. Export the diagnostic ZIP
   locally and attach only reviewed, redacted evidence to a public report.

Frame-to-pointer timing ends at coordinate publication. It excludes display
presentation. Compare sensor delivery only on REALTIME clocks. On UNKNOWN
clocks report time from analyzer receipt. Do not add overlapping durations or
compare pre-#130 pipeline age directly to this metric.

## Historical local fingertip tracking evaluation

The local research branch builds on `be8513b`, the observed main and successful-APK reference. Commit `768cae9` refines accepted fingertip patch matches using four cached correlation neighbors. The change affects visual fingertip position during image tracking. In paired synthetic JVM replay, mean/p95 error fell from 0.314/0.622 to 0.137/0.406 image pixels. Both trackers had zero measured stationary jitter, visible-frame dropouts and false matches on these inputs. Median-run mean/p95 search time was 259/426 µs for integer and 258/419 µs for refined tracking. The 640×480 subset had a small latency increase. Physical-device acceptance is pending. [Methods, scenario results and device checks](docs/EVIDENCE_LEDGER.md#2026-12-11--local-subpixel-tracking-and-native-mediapipe-evaluation)

Retain the subpixel implementation for device validation. Keep the shipped MediaPipe Tasks dependency at 1.0.0. Version 1.3.0 requires raising the app's minimum Android API from 26 to 28. The isolated 1.2.3 build did not establish a device performance benefit, and its ARM64 JNI binary is larger. Native loading on API 26–27 also requires verification for the current runtime.

To reverse the implementation and keep its evidence, run `git revert 768cae98a1cadb9731a383e45e9b80ff7a5e2b22` on the local research branch. The Maven dependency and model pins already match the baseline. To reproduce the integer tracker comparison without reverting, run `tools/benchmarks/run_fingertip.sh be8513bf7717eb70804f39b470580eb3e66f13f7`.

## Source of truth

- `main` is the current repository source.
- `baseline-successful-apk` is the newest **CI-verified APK-producing build reference**. Resolve it dynamically; never hard-code an old commit as the development baseline.
- Physical behavior is accepted only when device evidence is tied to the exact APK/commit/run. CI success is not device usability proof.
- `known-good/commit-50` remains historical rollback evidence, not the current development target.

## Current working architecture

- CameraX latest-frame analysis with prompt image cleanup and stale-frame protection.
- On-device MediaPipe vision with GPU-first / CPU-fallback behavior.
- Explicit control-hand ownership and camera-time observation authority.
- Gesture-first mapped actions that can operate independently of pointer rendering.
- Precision pointer mapping/filtering as a secondary control path.
- Thumb-to-middle-finger pinch interaction with anchored click coordinates and native accessibility dispatch.
- Accessibility global actions, bounded touch injection, foreground-safety checks, and action epochs.
- Guided calibration, persisted mappings/settings, diagnostics/replay tooling, and local evidence export.
- Debug and minified release APK production in GitHub Actions with package/model/signing/checksum verification.

## November 2026 stabilization pass

### Pinch, provenance, recovery, and precision

PR #75 merged the latest pinch-confirmation and tracking hardening work after successful Aergis CI and CodeQL. The change set includes brief-threshold-fluctuation tolerance with release-to-rearm protection, stronger frame/input provenance, controlling-hand continuity, edge/near-camera recovery work, and PRECISION/anchored-click protections.

This is **remotely verified code**, not a physical-device acceptance claim. The Galaxy A54 still needs exact-APK validation for deliberate clicks, false clicks, release/reclick, partial-hand recovery, edge motion, second-hand appearance, pointer-off gesture navigation, latency, and sustained use.

### Live diagnostics

PR #77 originally added the bounded in-memory timeline. Current source also wires
the `AergisDevLoop` observer to `DevLoopWorker`, action correlation, persistence,
relay/snapshot exports and collector/replay tools. These observe existing input
authority; they do not gain command authority. Their presence does not prove
complete automatic diagnosis or negligible overhead on a physical device.

### Latest merged camera recovery work

PRs #98–#101 added scheduling-failure recovery, exact-size frame-buffer reuse,
bounded retained buffers and isolation of error-reporting failures from the frame
drain. Main and the CI build reference resolved to `c6aa7f4` during this follow-up;
both Aergis CI and CodeQL passed for that source. Resolve references again for
future changes. No device performance improvement is claimed from these checks.

### Pointer authority cleanup

PR #78 removed the unreferenced legacy `pointer/PointerController.kt` and `pointer/ClickManager.kt`. Current runtime pointer/click authority remains in the active recognition, mapping/filter, pinch, and accessibility-dispatch pipeline. This reduces ambiguity without intentionally changing runtime behavior.

## Verification posture

Every functional PR must keep these gates separate:

1. **Static/host evidence:** focused unit tests and deterministic replay where applicable.
2. **Aergis CI:** full unit suite, Android lint, debug APK, minified release APK, APK verification, signing smoke test, checksums, and artifacts.
3. **CodeQL:** Java/Kotlin analysis.
4. **Main verification:** the merged `main` commit must pass its APK-producing workflow before `baseline-successful-apk` advances.
5. **Device gate:** camera, MediaPipe delegate, pointer, gestures, click reliability, tracking recovery, latency, thermal behavior, and actual Android outcomes require physical-device evidence.

A change does not become a functional baseline merely because it compiles or CI is green.

## Current device evidence / unresolved behavior

The latest retained device evidence still shows substantial tracking interruption and latency under real use. Subsequent code changes may address parts of those failures, but they require a new exact-APK Galaxy A54 test before any improvement is claimed.

Highest-priority device checks:

- normal-posture repeated thumb-middle clicks on labelled targets;
- false-click rate, one tap per held contact, release-to-rearm, rapid re-click,
  separately mapped long press and precision-drag start/release;
- hand loss/reacquisition, partial-hand visibility, frame edges, and near-camera motion;
- stable controlling-hand ownership when a second hand appears;
- pointer-off gesture navigation, selection, scrolling, Back/Home/Recents, and pointer toggle;
- anchored click location and PRECISION smoothness;
- camera delivery age, inference age/result cadence, and sustained thermal behavior;
- pause/resume, protected screens, orientation change, service restart, and stale-action cancellation.

## Repository / release hygiene

- GitHub Actions are the build authority and use pinned action revisions.
- The public preview signing key is intentionally checked in and is **not** a production key.
- Production signing material belongs only in the restricted GitHub environment/secrets path; local private keystores are ignored by Git.
- Keep engine, dependency, UI, persistence, and release changes in logically coherent PRs; avoid unrelated rewrites.
- Do not delete or overwrite historical rollback/device-evidence refs merely to reduce branch count.

## Administrative gap

The rules inspected on 2026-11-15 include an active ruleset blocking deletion and
non-fast-forward updates and requesting Copilot review. They do not require pull
requests or successful CI/CodeQL status checks. Add those required gates while
preserving existing protection. This is repository administration, not an
application-code change. Exact remaining steps are in
[the audit follow-up](docs/audits/2026-11-15-follow-up.md).

## Next engineering gate

Finish the exact-APK Galaxy A54 acceptance pass for the merged pinch/tracking work before promoting physical behavior. Continue live diagnostics in small stages so observation can improve without gaining action authority or adding latency to CameraX/inference/accessibility paths.
