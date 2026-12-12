# Build and delivery

## Version policy

Edit `product.version` and `product.channel` in `baseline.properties` together
during milestone review. Use PATCH for compatible fixes, MINOR for new capabilities
and MAJOR for incompatible changes or a major product milestone. Keep the
milestone notes in `CHANGELOG.md` concise. Builds do not commit generated notes.

- **preview** covers active development.
- **beta** requires passing CI and a recorded physical pass of the core device
  checks below, with remaining limitations listed.
- **rc** requires a frozen candidate, full regression and update checks, and
  a reviewed forward rollback path.
- **stable** requires explicit production acceptance. Only the production workflow
  emits a plain version for this channel. Ordinary CI continues to emit previews.

CI adds the workflow run number to the channel. A retry retains the number and
Android version code. Run ID and attempt distinguish retries. The preview code is
the configured floor plus the Aergis CI run number. Never reset the workflow's
number sequence. Manual production candidates use their own increasing namespace,
including rollback. See [Production releases](PRODUCTION_RELEASES.md).

## What to download

| GitHub artifact | Contents |
|---|---|
| Aergis-ARM64-Installable | One signed APK with ARM64 libraries, R8 and resource shrinking |
| Aergis-Universal-Debug | One signed, debuggable APK for all four supported ABIs |
| Aergis-Unsigned-Release | Minified universal APK for separate signing |
| Aergis-Verification | APK SHA-256 list, signing reports, badging, byte counts and baseline.json |
| Aergis-Diagnostics | Existing DevLoop Toolbox installer ZIP |
| Aergis-Test-Reports | Test, lint and diagnostic evidence, dependency probe and R8 maps |
| Aergis-Changelog | changelog.md and changelog.json for the tested revision |

Use About → Build Information to copy or share the installed identity. GitHub
controls open the matching workflow attempt and its changelog summary in a
browser. Local builds disable these links. A dirty suffix identifies a working
tree based on the displayed SHA. The commit alone cannot reproduce local edits.
Use the external APK digest to distinguish binaries.

Main compares against the successful build ref captured at checkout. PR validation
uses the event's base SHA and checked-out merge revision. Merged commits are listed
once without the merge wrapper. Subject prefixes categorize work. Unrecognized
subjects appear in Other changes. Missing, unrelated or unchanged history is
reported explicitly. Comparable APK bytes come from retained, successful main
artifacts for the exact base, including the previous combined format. Sizes do
not affect acceptance. Production drafts compare with the preceding reachable
production tag when available. No changelog is bundled in the APK.

## Local build

Use Java 17, SDK 36, Python 3.11 or later, and a clean output directory for staging.
Set the timestamp once so that all tasks share the same build identity.

```sh
export AERGIS_BUILD_DATE="$(date -u +%FT%TZ)"
./gradlew --dependency-verification strict test :app:lint :app:assembleDebug :app:assembleRelease :app:assembleArm64
python3 tools/build_delivery.py
python3 tools/changelog.py
```

The local version ends in `.local` and uses the configured floor by default.
For an authorized in-place local preview test, set `AERGIS_LOCAL_VERSION_CODE`
to the **currently installed** compatible preview code before all steps.
This preserves ordering for the next CI update. Use a fresh `build/delivery`
directory for each staging run. To compare local bytes offline, set
`AERGIS_BASE` to the full baseline SHA before staging and
`AERGIS_PREVIOUS_ARCHIVE` to its verification ZIP (or legacy combined artifact)
when generating notes. The CI checks compare expected metadata with
the merged APK manifest, inspect both models and JNI packaging, verify preview
signatures, check alignment and hash the actual outputs.

## Device check and rollback

1. Record the exact APK digest, run, version code, signer and the existing device
   settings. Confirm the package and certificate match. Stop if the installed
   code exceeds the replacement or the signer differs. Never uninstall or clear
   storage as an update shortcut.
2. On the Galaxy A54, use `adb install -r path/to/preview.apk`. Compare About
   with the verification artifact and inspect `adb shell dumpsys package com.airgesture.control`.
3. Check saved settings, calibration and mappings, camera and accessibility access,
   offline pointing, taps, drag pickup and release, Gaze Lab, recording and export,
   and DevLoop evidence. Check that Copy and Share match About and that both
   links reach the correct attempt. Record physical acceptance separately.
4. To revert only the ARM64 packaging, reinstall the signed universal debug
   APK from the same run using `adb install -r`. To revert functionality, choose
   a previously accepted source compatible with the current saved data. Rebuild
   it with the same preview identity and an equal or higher code through a new
   approved CI run. Verify certificate, package, data compatibility and hashes
   before installing. An older version code normally cannot replace a newer one.
   For private installations use the separate production rollback workflow.
