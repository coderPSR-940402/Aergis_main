# Aergis Android code audit

**3 December 2026 · coderPSR-940402/Aergis_main · base `67c0a78540de7cdfc3db4b875e21cba40423a55a`**

The highest-impact findings were in the shipped Android permissions, recording retention, and release dependency graph. The changes below address those paths directly. There is no measured improvement claim for hand recognition, gaze accuracy, or camera latency.

## Baseline and coverage

GitHub main, the build reference `baseline-successful-apk`, and the initially clean local branch `work` resolved to the same commit. Aergis CI run 516 and CodeQL run 508 succeeded there. The evidence ledger associates its last explicit device acceptance with CI 50 at `f4e5194`. It records that the owner did not supply the installed APK digest. That acceptance cannot establish the behavior of the current build. [Baseline CI](https://github.com/coderPSR-940402/Aergis_main/actions/runs/46812777534) · [Baseline CodeQL](https://github.com/coderPSR-940402/Aergis_main/actions/runs/46812777597) · [Device evidence](../EVIDENCE_LEDGER.md)

| Area | Inspection and limits |
|---|---|
| Android application | Indexed all 146 production Kotlin files and mapped symbol references across source and tests. Compiled and linted the app. Manually traced the entry points and affected paths below. Individual UI components, filters and state machines received varying levels of manual review. |
| Tests and resources | Indexed all 138 Kotlin test sources and both data fixtures. Parsed all tracked XML and Python source. Read affected tests and ran the host and Android checks. The Android suite uses JVM and Robolectric simulations. |
| Build and dependencies | Reviewed Gradle configuration, wrapper checksum, model size and hash checks, signing separation, manifest merger output, and the release runtime graph. Queried OSV by exact Maven coordinate for all 434 baseline verification-metadata components. |
| CI and release | Reviewed all four workflow definitions, event filters, permissions, signing separation, APK checks, and the build-reference update. Tested disposable signing locally. Remote branch protection, production credentials and Play distribution were outside the observed evidence. |
| Documentation and operations | Inventoried the product docs and historical plans. Cross-checked the README, repository instructions, evidence ledger and capability matrix against source and packaging. Historical plans were sampled. |
| Assets and generated files | No Git submodules. Inspected wrapper and signing integrations, model hashes and APK contents. Generated Gradle caches, native dependency internals, model weights, and individual historical screenshots received no manual code review. |

[File inventory and production reference index](2026-12-03-inventory.md)

## Findings and changes

Locations refer to the working tree. P1 denotes a major privacy or data-integrity issue. P2 describes a functional or verification defect.

| Priority | Evidence and impact | Change and acceptance check |
|---|---|---|
| P1 · privacy · confirmed | The source manifest declares on-device camera processing. The pre-change APK nevertheless requested Internet permission. Android's release manifest-merger report attributed the permission to DataTransport's CCT backend 3.1.0. This establishes capability only. | Strip the inherited permission in `app/src/main/AndroidManifest.xml`. Check the compiled APK in `tools/verify_apk.py` and run that check on both variants in CI. |
| P1 · recording loss · confirmed from code | `TestingTools.kt:236` invoked retention after writing the new PDF and ZIP. `RecordingLibrary.kt:19` could delete that same directory when its size alone exceeded 100 MiB, leaving a READY result with missing files. The README also promised indefinite retention. | Require the export directory as a protected argument, count it against both limits, and evict older evidence first. The new regression uses a sparse file above the real limit and reopens both output paths. Updated product copy describes rotation and permanent export. |
| P2 · release dependencies · confirmed versions | The original release graph selected Guava 27.0.1-android and protobuf-javalite 4.26.1 through MediaPipe. OSV matched three Guava advisories and one Protobuf advisory. Application-level reachability was not demonstrated. | Added Android Guava 33.7.2 and javalite 4.27.5 constraints in `app/build.gradle.kts`. Keep the pinned MediaPipe models and check release resolution, trusted checksums, R8, APK packaging and tests. |
| P2 · device compatibility · confirmed | Pre-change `aapt dump badging` reported an implied required `android.hardware.camera` because of the CAMERA permission. This excludes front-camera-only devices from feature-filtered distribution, although capture selects `DEFAULT_FRONT_CAMERA`. | Explicitly declare the rear camera optional. Check the built APK's camera feature alongside its offline permission contract. |
| P2 · measurement accuracy · confirmed | `GestureRecognitionEngine.analyze` recorded the entire analysis callback as top-level inference time. The PDF used that value and counted missing timings as zero. The more precise per-stage data could therefore disagree with the report. | Time the native inference call. Record unavailable samples as JSON null. For older recordings use the separate stage timing when present. Summary and PDF show the measured sample count or an unavailable result. The regression exercises fresh export and recovery. |
| P2 · recording analysis · confirmed by replay | Neither Android's comparison run nor the host analyzer named the pointer anchor as a comparison boundary. On a three-frame trace with a dropout and a change from palm to fingertip, the original analyzer reported a 0.60 normalized-unit reacquisition jump between different anatomical points. | Add the anchor to both run contexts and the host reacquisition identity. The same trace now returns no comparable reacquisition. Recordings that omit the anchor still work. Updated the UI and README to list the fourth recorded filter, Classic. |
| P2 · CI coverage · confirmed | The independent dependency verifier's PR path filter omitted the file it verifies. A change solely to `gradle/verification-metadata.xml` skipped that job. | Include the metadata path in `.github/workflows/dependency-verification.yml:9`. A metadata-only PR now matches the filter. GitHub execution of the revised workflow awaits a PR. |

Guava advisories and Protobuf advisory data were checked against the baseline on 3 December. [Temporary-directory handling](https://osv.dev/vulnerability/GHSA-7g45-4rm6-3mm3) · [Information disclosure](https://osv.dev/vulnerability/GHSA-5mg8-w23w-74h3) · [Collection deserialization](https://osv.dev/vulnerability/GHSA-xxph-c9ww-hj94) · [Protobuf parsing](https://osv.dev/vulnerability/GHSA-735f-pc8j-v9w8)

## Application workflows

| Workflow | Path reviewed | Failure or recovery behavior |
|---|---|---|
| Start and stop control | MainActivity permission result → session policy → GestureCaptureService → CameraX → bounded frame queue → GestureRecognitionEngine | Permission refusal is surfaced in the launcher. The capture service checks permission and camera binding. Camera images are closed after copying. Shutdown discards pending frames and schedules native disposal on the inference executor. |
| Aim, pinch and dispatch | Frame input and timestamps → admission and owner selection → pointer anchor, mapping, filters and pinch controller → AirRuntime → visible overlay → accessibility dispatch | Frame age, input and action epochs, foreground safety and the applied hotspot constrain queued input. Main-thread dispatch rechecks authority. Native gesture callbacks and the drag watchdog determine outcomes. Actual OEM cancellation and dispatch latency remain device checks. |
| Semantic navigation and settings | Saved mappings → gesture transaction → accessibility service → screen navigator, range, scroll or platform action → feedback | Navigation retains an identified target across valid updates. Platform submission, confirmation and rejection have separate paths. Protected-screen classification depends on package and class information supplied by Android. |
| Pointer calibration and gaze | MainActivity calibration → hand/orientation/anchor-specific profile store → live mapper. GazeLabActivity → calibration model → held-out validation → optional gaze worker | Profiles validate before use. Gaze calibration is session/display-specific. Live gaze uses an application context, bounds and freshness checks. The lint warning about the worker does not establish an activity leak. |
| Practice and product UI | Compose navigation → PracticeRuntime → PracticeSession and teaching → displayed trial feedback | Runtime mode and input epoch gate practice observations. Compose and Robolectric exercise navigation and mapping. Screen-reader, switch-access and OEM layout behavior need device testing. |
| Record, recover, share | TestingTools → DiagnosticFrameData → DiagnosticSession → PDF/ZIP → RecordingLibrary → Android document picker or FileProvider | Writes and export use a serial worker. Raw logs support recovery. The share provider is non-exported and grants URI access. Save copies on an I/O dispatcher. The protected newest export can temporarily exceed the whole storage budget. |
| Developer diagnostics | AergisDevLoop → live diagnostic store and session → DUMP-protected read-only provider → host collector and replay | Replay correlates timestamps and request IDs. Host fixture tests exercise interrupted, partial and stale evidence. A physical bridge or live phone was unavailable. |

## Remaining risk

The baseline advisory scan also matched build or test metadata for Guava JRE, Commons Lang, Apache HttpClient, jose4j, Bouncy Castle and JDOM. These coordinates did not appear in the baseline release runtime graph. Identify the owning build plugin or test tool and upgrade it with its compatibility tests. Membership in historical checksum metadata alone does not prove a component is used by a given task.

The packaged app has powerful accessibility capabilities. The supported-device risk still requires testing actual camera acquisition, fresh palm and fingertip calibration, repeated and interrupted gestures, rotation, an inaccessible window, and protected foregrounds. A physical phone is also needed to exercise the native MediaPipe path with the updated runtime libraries. Repository tests and generated artifacts cover different evidence.

## Local verification on 4 December 2026

| Check | Result |
|---|---|
| Host tools | 95 tests passed with `python3 -m unittest discover -s tools -p 'test_*.py'`. Before the changes, 93 host tests passed. |
| Android build | `./gradlew --offline --dependency-verification strict --max-workers=2 test :app:lint :app:assembleDebug :app:assembleRelease` succeeded using Java 17, SDK 36, the populated Gradle cache and both pinned models. The first offline attempt lacked a Compose mapping dependency. The final build used the verified download. |
| Minification | The Guava upgrade exposed a MediaPipe reference to `javax.annotation.Nullable` during R8 processing. Restoring the existing jsr305 3.0.2 dependency explicitly resolved it. The final minified release assembled with the original shrinker checks. |
| Android tests | Forced a fresh run of all 871 JVM/Robolectric tests with the exported DevLoop replay. All passed with zero skips. |
| Android lint | Zero errors and 247 warnings, including 192 unused resource warnings. The remaining warnings are visible in `app/build/reports/lint-results-debug.html`. |
| APK inspection | Both APKs passed `tools/verify_apk.py --check-device-contract` with Build Tools 36 aapt, version code 1000 and version name 0.10.0-preview. Both contain the two pinned models, declare the rear camera optional and omit Internet permission. |
| Signing | The debug APK passed apksigner verification and its signing certificate matched `ci/preview-certificate.sha256`. The release APK is unsigned. The isolated signing smoke test passed its disposable-key, checksum, signer rejection and cleanup cases. |
| Diagnostics | The exported DevLoop log and provider snapshot produced one correlated success and one correlated failure, and reconstructed the same session without logcat. The generated sample PDF opened as a four-page document. |
| Dependency provenance | Independently downloaded all 12 newly introduced artifacts or metadata files and compared their SHA-256 values with the new entries. All matched. A second fresh download compared all 755 entries across 442 components, with zero mismatches and zero unavailable artifacts. The original 743 pins were preserved. Fresh artifact requests used the Cloud network proxy and the verifier's official repository, redirect, size and digest checks. |
| Release advisories | A follow-up OSV query returned zero matches for the exact patched Guava Android and protobuf-javalite versions. Advisory databases can change. |
| Device | ADB reported zero attached devices. Physical camera, gesture recognition, platform dispatch and accessibility acceptance remain open. |

Both APKs are local builds from the reviewed working tree. Debug SHA-256 is `92e695b2425c28e3d7f8675658b3ab554a8b250a08eadc96339dde9d58440aa3`. Unsigned release SHA-256 is `239598ae1d30d9bec48a39418d578e947fb23169a4890675223edca82470acf9`. Rollback for this local change set is the recorded base revision. CI 516 is the verified pre-change build reference.
