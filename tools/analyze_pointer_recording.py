#!/usr/bin/env python3
"""Summarize local Aergis diagnostic ZIPs. Standard library; works in Termux."""
import argparse
import bisect
import collections
import json
import math
import pathlib
import statistics
import zipfile


def read_records(text):
    """Keep a boundary marker for damaged lines in an interrupted recording."""
    records = []
    for line in text.splitlines():
        if not line.strip():
            continue
        try:
            record = json.loads(line)
            records.append(record if isinstance(record, dict) else None)
        except (ValueError, TypeError):
            records.append(None)
    return records


def point(value):
    if not isinstance(value, dict):
        return None
    x, y = value.get("x"), value.get("y")
    if type(x) in (int, float) and type(y) in (int, float) and 0 <= x <= 1 and 0 <= y <= 1:
        return float(x), float(y)
    return None


def valid_milliseconds(value):
    return type(value) in (int, float) and 0 <= value <= 2**63 - 1


def distance(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def metrics(rows, mode, segment):
    if not rows:
        return {"samples": 0}
    values = [r[mode] for r in rows]
    errors = [distance(r[mode], r["raw"]) for r in rows]
    steps = [distance(a, b) for a, b in zip(values, values[1:])]
    acceleration = [math.hypot(c[0] - 2*b[0] + a[0], c[1] - 2*b[1] + a[1])
                    for a, b, c in zip(values, values[1:], values[2:])]
    mean = tuple(sum(p[i] for p in values) / len(values) for i in (0, 1))
    times = [r["time"] for r in rows]

    def delayed_raw(time):
        index = bisect.bisect_left(times, time)
        if index == 0 or index >= len(rows):
            return None
        a, b = rows[index-1], rows[index]
        delta = b["time"] - a["time"]
        if delta <= 0 or delta > 150:
            return None
        f = (time - a["time"]) / delta
        return tuple(a["raw"][i] + (b["raw"][i] - a["raw"][i]) * f for i in (0, 1))

    # Fit causal delay against the measured trajectory. Not capture-to-display latency.
    lag = None
    if segment in ("TRAVEL", "FAST") and times[-1] - times[0] >= 1000:
        candidates = []
        for delay in range(0, 335, 5):
            comparisons = [(r[mode], delayed_raw(r["time"] - delay)) for r in rows
                           if r["time"] - times[0] >= 335]
            errors_at_delay = [distance(a, b)**2 for a, b in comparisons if b is not None]
            if errors_at_delay:
                candidates.append((sum(errors_at_delay) / len(errors_at_delay), delay))
        if candidates:
            lag = min(candidates)[1]

    settling = []
    if segment == "FAST":
        for i in range(1, len(rows)):
            if distance(rows[i]["raw"], rows[i-1]["raw"]) < .045:
                continue
            for index in range(i, len(rows)):
                r = rows[index]
                if r["time"] - rows[i]["time"] > 500:
                    break
                if distance(r[mode], rows[i]["raw"]) < .02:
                    settling.append(r["time"] - rows[i]["time"])
                    break

    return {
        "samples": len(rows),
        "stationaryJitterRms": math.sqrt(sum(distance(p, mean)**2 for p in values) / len(values)) if segment == "STATIONARY" else None,
        "meanDistanceToLatestMeasurement": sum(errors) / len(errors),
        "maxDistanceToLatestMeasurement": max(errors),
        "pathLength": sum(steps),
        "secondDifferenceRms": math.sqrt(sum(a*a for a in acceleration) / len(acceleration)) if acceleration else 0,
        "estimatedMeasurementLagMs": lag,
        "fastFirstArrivalMeanMs": sum(settling) / len(settling) if settling else None,
        "edgeReach": {"minX": min(p[0] for p in values), "maxX": max(p[0] for p in values),
                      "minY": min(p[1] for p in values), "maxY": max(p[1] for p in values)},
    }


def touch_evidence(events):
    """Conservative association only. Local touches can also come from a human."""
    rows = [e for e in events if isinstance(e, dict)]
    def valid(e, *keys):
        return all(type(e.get(k)) in (float, int) and math.isfinite(e[k]) for k in keys)

    downs = [e for e in rows if e.get("event") == "local_touch" and e.get("phase") == "DOWN"
             and valid(e, "downTimeMs", "pixelX", "pixelY")]
    downs.sort(key=lambda e: e["downTimeMs"])
    times = [e["downTimeMs"] for e in downs]
    responses = collections.Counter(e["downTimeMs"] for e in rows
                                    if e.get("event") == "target_response" and valid(e, "downTimeMs"))
    candidates = []
    uses = collections.Counter()
    for e in rows:
        if e.get("event") != "action_requested" or e.get("action") != "TAP":
            continue
        matches = []
        if valid(e, "timestampMs", "visiblePixelX", "visiblePixelY"):
            t = e["timestampMs"]
            for d in downs[bisect.bisect_left(times, t):bisect.bisect_right(times, t + 100)]:
                if (abs(d["pixelX"] - e["visiblePixelX"]) <= 1 and
                        abs(d["pixelY"] - e["visiblePixelY"]) <= 1):
                    matches.append(d["downTimeMs"])
        uses.update(matches)
        candidates.append((e.get("requestId"), matches))
    result = []
    for request, matches in candidates:
        if not matches:
            status = "UNKNOWN"
        elif len(matches) != 1 or uses[matches[0]] != 1 or responses[matches[0]] > 1:
            status = "AMBIGUOUS"
        else:
            status = "TARGET_RESPONSE" if responses[matches[0]] else "LOCAL_DOWN_ONLY"
        result.append(dict(requestId=request, evidence=status))
    return result


def retained_cadence(frames):
    """Use elapsed time across positive intervals, including long stalls."""
    previous = last_result = None
    elapsed = result_elapsed = intervals = result_intervals = maximum = 0
    for frame in frames:
        t = frame.get('timestampMs') if isinstance(frame, dict) else None
        if not valid_milliseconds(t):
            previous = last_result = None
            continue
        if previous is not None:
            if t > previous:
                gap = t - previous
                intervals += 1
                elapsed += gap
                maximum = max(maximum, gap)
            else:
                last_result = None
        previous = t
        if isinstance(frame.get('timing'), dict) and valid_milliseconds(frame.get('resultTimestampMs')):
            if last_result is not None:
                result_intervals += 1
                result_elapsed += t - last_result
            last_result = t
    return {
        'retainedFrameIntervals': intervals,
        'maximumFrameGapMs': maximum,
        'retainedFrameHz': 1000 * intervals / elapsed if intervals else None,
        'retainedResultHz': 1000 * result_intervals / result_elapsed if result_intervals else None,
    }


def distribution(values):
    return {'samples': len(values), 'median': statistics.median(values),
            'p95': sorted(values)[math.ceil(.95 * len(values)) - 1]}


def operational_summary(frames, events):
    """Summarize observations independently of optional pointer comparisons."""
    cadence = retained_cadence(frames)
    frames = [f for f in frames if isinstance(f, dict)]
    events = [e for e in events if isinstance(e, dict)]
    times = [f['timestampMs'] for f in frames if valid_milliseconds(f.get('timestampMs'))]
    timings = collections.defaultdict(list)
    pointer_by_clock = collections.defaultdict(list)
    contacts = []
    for event in events:
        if event.get('event') == 'overlay_applied' and valid_milliseconds(event.get('queueToAppliedMs')):
            timings['queueToAppliedMs'].append(event['queueToAppliedMs'])
        if (event.get('event') == 'overlay_applied' and event.get('visible') is True
                and valid_milliseconds(event.get('exposureToOverlayMs'))):
            timings['exposureToOverlayMs'].append(event['exposureToOverlayMs'])
    for frame in frames:
        if isinstance(frame.get('contact'), dict):
            contacts.append(frame['contact'])
        for key in ('diagnosticOverheadMs', 'recorderQueueMs', 'jpegEncodeMs', 'landmarkEncodeMs'):
            if valid_milliseconds(frame.get(key)):
                timings[key].append(frame[key])
        timing = frame.get('timing')
        if isinstance(timing, dict):
            if valid_milliseconds(timing.get('frameToPointerMs')):
                source = timing.get('timeSource')
                clock = source if isinstance(source, str) and source else 'UNKNOWN'
                pointer_by_clock[clock].append(timing['frameToPointerMs'])
            # Unknown sensor clocks can measure receipt-to-decision only.
            if timing.get('timeSource') == 'CAMERA_ELAPSED_REALTIME':
                for key in ('sensorDeliveryMs', 'ageAtDecisionMs'):
                    if valid_milliseconds(timing.get(key)):
                        timings[key].append(timing[key])
            elif valid_milliseconds(timing.get('ageAtDecisionMs')):
                timings['receiptToDecisionMs'].append(timing['ageAtDecisionMs'])
            for key in ('analyzerExecutorQueueMs', 'analyzerGapMs', 'captureCopyAndReleaseMs',
                        'inferenceQueueMs', 'workerPixelPreparationMs', 'mpImageBuildMs', 'decisionMs',
                        'frameAgeAtStartMs', 'captureToAnalysisMs', 'preprocessMs',
                        'inferenceMs', 'publishMs'):
                if valid_milliseconds(timing.get(key)):
                    timings[key].append(timing[key])
    if len(pointer_by_clock) == 1:
        timings['frameToPointerMs'] = next(iter(pointer_by_clock.values()))

    def counts(records, field):
        return dict(collections.Counter(r[field] for r in records
                                       if isinstance(r.get(field), str)))
    requests = {e['requestId']: e['action'] for e in events
                if e.get('event') == 'action_requested' and type(e.get('requestId')) is int
                and isinstance(e.get('action'), str)}
    by_action = collections.defaultdict(collections.Counter)
    unpaired = 0
    for event in events:
        if event.get('event') != 'action_outcome':
            continue
        request_id = event.get('requestId')
        action = requests.get(request_id) if type(request_id) is int else None
        if action is None or not isinstance(event.get('outcome'), str):
            unpaired += 1
        else:
            by_action[action][event['outcome']] += 1
    return {
        **cadence,
        'frameToPointerMsByClock': {key: distribution(values) for key, values in pointer_by_clock.items()},
        'contactStates': counts(contacts, 'state'),
        'contactRejections': counts(contacts, 'rejection'),
        'durationMs': max(times) - min(times) if len(times) >= 2 else None,
        'commands': {
            'pointerDisabledGestureFrames': sum(f.get('pointerEnabled') is False and
                f.get('gesturesEnabled') is True for f in frames),
            'eligibleFrames': sum(f.get('commandsAllowed') is True for f in frames),
            'poseReasons': counts(frames, 'commandPoseReason'),
            'requestedActions': counts([e for e in events if e.get('event') == 'action_requested'], 'action'),
            'outcomes': counts([e for e in events if e.get('event') == 'action_outcome'], 'outcome'),
            'outcomesByAction': {action: dict(outcomes) for action, outcomes in by_action.items()},
            'unpairedOutcomes': unpaired,
        },
        'selectionEvents': counts([e for e in events if e.get('event') == 'selection_changed'], 'kind'),
        'pipelineTimingMs': {key: distribution(values) for key, values in timings.items()},
    }


def analyze(frames, events, metadata):
    groups = collections.defaultdict(list)
    labels = {}
    run_counts = collections.Counter()
    previous_context = None
    previous_time = None
    run = None
    context_fields = ("filterMode", "commandOwnerId", "pointerAnchor", "calibration", "actionEpoch", "rotation")
    reasons = collections.Counter()
    visibility_interruptions = 0
    previous_visible = None
    previous_candidates = None
    previous_identity = None
    identity_fields = ("filterMode", "commandOwnerId", "pointerAnchor", "calibration", "rotation")
    missing_since_last = False
    optional_modes = ("precision", "classic")
    modes = ("current", "vc49", *optional_modes)
    reacquisition = {mode: [] for mode in modes}
    invalid = 0
    for frame in frames:
        if not isinstance(frame, dict):
            invalid += 1
            missing_since_last = True
            previous_candidates = None
            previous_visible = None
            run = None
            continue
        reason = frame.get("pointerRejection", frame.get("reason"))
        reasons[reason if isinstance(reason, str) else "UNKNOWN"] += 1
        visible = frame.get("cursorVisible")
        if visible is not None:
            visibility_interruptions += previous_visible is True and visible is False
            previous_visible = visible
        segment = frame.get("testSegment")
        if not isinstance(segment, str):
            segment = "UNLABELLED"
        context = (segment, *(frame.get(key) for key in context_fields))
        identity = tuple(frame.get(key) for key in identity_fields)
        if frame.get("ownerChanged", False) or (previous_identity is not None and any(
                frame.get(key) is not None and frame.get(key) != previous_identity[i]
                for i, key in enumerate(identity_fields))):
            previous_candidates = None
        comparison = frame.get("comparison")
        comparison = comparison if isinstance(comparison, dict) else {}
        timestamp = frame.get("timestampMs")
        raw, current, vc49 = (point(comparison.get(key)) for key in ("mappedTip", "current", "vc49"))
        optional = {mode: point(comparison.get(mode)) for mode in optional_modes}
        context += tuple(value is not None for value in optional.values())
        changed = context != previous_context or frame.get("ownerChanged", False)
        candidates = {"current": current, "vc49": vc49}
        candidates.update((mode, value) for mode, value in optional.items() if value is not None)
        if not valid_milliseconds(timestamp) or None in (raw, current, vc49):
            invalid += 1
            missing_since_last = True
            run = None
            continue
        if (missing_since_last and previous_candidates and identity == previous_identity and
                previous_time is not None and 0 < timestamp - previous_time <= 500):
            for mode, value in candidates.items():
                if mode in previous_candidates:
                    reacquisition[mode].append(distance(value, previous_candidates[mode]))
        if run is None or changed or previous_time is None or not 0 < timestamp - previous_time <= 150:
            run_counts[segment] += 1
            run = segment if run_counts[segment] == 1 else f"{segment}#{run_counts[segment]}"
            labels[run] = segment
        missing_since_last = False
        previous_candidates = candidates
        previous_context, previous_time = context, timestamp
        previous_identity = identity
        groups[run].append({"time": timestamp, "raw": raw, **candidates})
    overlay = [e for e in events if isinstance(e, dict) and e.get("event") == "overlay_applied"]
    return {
        **operational_summary(frames, events),
        "tapEvidence": touch_evidence(events),
        "tapEvidenceLimit": "Local DOWN within 0-100 ms and 1 px per axis, response by downTimeMs. Association only.",
        "dispatchDenials": [{k: e.get(k) for k in ("requestId", "stage", "reason")}
                            for e in events if isinstance(e, dict) and e.get("event") == "dispatch_denial"],
        "sourceCommit": metadata.get("sourceCommit"), "historicalSource": metadata.get("historicalSource"),
        "frames": len(frames), "invalidOrUncomparedFrames": invalid,
        "unreadableFrameRecords": sum(not isinstance(f, dict) for f in frames),
        "unreadableEventRecords": sum(not isinstance(e, dict) for e in events),
        "pointerVisibilityInterruptions": visibility_interruptions, "rejections": dict(reasons),
        "overlayEvents": len(overlay), "overlayHiddenEvents": sum(not e.get("visible", False) for e in overlay),
        "reacquisitionMaxDiscontinuity": {k: max(v) if v else None for k, v in reacquisition.items()},
        "segments": {s: {mode: metrics(rows, mode, labels[s]) for mode in modes if mode in rows[0]} for s, rows in groups.items()},
        "limits": ["Normalized screen units. Raw landmarks are measurements, not ground truth.",
                   "Estimated lag is relative to measured tips, not end-to-end camera/display latency.",
                   "FAST first arrival measures entry within 0.02 of a measured step target, not sustained settling.",
                   "Each segment key describes one contiguous run; #2 etc. mark later runs of the same label.",
                   "Runs split at missing comparisons, owner/filter/calibration/epoch/rotation changes and gaps over 150 ms.",
                   "Label STATIONARY only while holding one fixed target. Relabel when moving to another target.",
                   "CameraX skips before analysis are not inferred as detector-invalid frames.",
                   "SUBMITTED is not completion. Outcome totals are not paired to individual requests.",
                   "Unlabelled recordings cannot establish intended attempts, misses or false-positive rates.",
                   "frameToPointerMs is instrumented pipeline age, not measured display or Android response latency."]
    }


def read_frame_directory(directory):
    """Read both legacy and rolled local logs, preserving damaged-line markers."""
    frames = read_records((directory / "frames.jsonl").read_text())
    for path in sorted(directory.glob("frames-[0-9][0-9][0-9][0-9].jsonl")):
        frames.extend(read_records(path.read_text()))
    return frames


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", type=pathlib.Path)
    parser.add_argument("--output", type=pathlib.Path)
    args = parser.parse_args()
    if args.recording.is_dir():
        read = lambda name: (args.recording / name).read_text()
        archive = None
    else:
        archive = zipfile.ZipFile(args.recording)
        read = lambda name: archive.read(name).decode("utf-8")
    try:
        frames = read_frame_directory(args.recording) if archive is None else read_records(read("frames.jsonl"))
        try:
            events = read_records(read("events.jsonl"))
        except (FileNotFoundError, KeyError):
            events = []
        result = analyze(frames, events, json.loads(read("metadata.json")))
    finally:
        if archive:
            archive.close()
    output = args.output or args.recording.with_name(args.recording.stem + "-comparison.json")
    output.write_text(json.dumps(result, indent=2, allow_nan=False) + "\n")
    print(output)


if __name__ == "__main__":
    main()
