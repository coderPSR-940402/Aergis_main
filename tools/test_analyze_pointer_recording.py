import pathlib
import tempfile
import unittest
from analyze_pointer_recording import analyze, point, read_records, read_frame_directory


def frame(time, x=.2, segment='STATIONARY', **extra):
    p = {'x': x, 'y': .5}
    return dict(timestampMs=time, testSegment=segment,
                comparison=dict(mappedTip=p, current=p, vc49=p), **extra)


class TouchEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.tap = dict(event="action_requested", action="TAP", requestId=5,
                        timestampMs=100, visiblePixelX=90.5, visiblePixelY=200)
        self.down = dict(event="local_touch", phase="DOWN", downTimeMs=200, pixelX=91, pixelY=200)
        self.hit = dict(event="target_response", downTimeMs=200)

    def check(self, expected, *events):
        data = analyze([], [self.tap, *events], {})
        self.assertEqual(expected, [r["evidence"] for r in data["tapEvidence"]])

    def test_response_requires_corresponding_touch(self):
        self.check(["UNKNOWN"], self.hit)
        self.check(["TARGET_RESPONSE"], self.hit, self.down)
        self.check(["LOCAL_DOWN_ONLY"], self.down, dict(self.hit, downTimeMs=201))

    def test_outside_window_and_bad_coordinates(self):
        for change in [dict(downTimeMs=201), dict(downTimeMs=99), dict(pixelY=202),
                       dict(pixelX=None), dict(pixelY=True), dict(phase="UP")]:
            self.check(["UNKNOWN"], None, dict(self.down, **change))

    def test_do_not_credit_overlapping_requests(self):
        self.check(["AMBIGUOUS", "AMBIGUOUS"], dict(self.tap, requestId=6), self.down, self.hit)
        self.check(["AMBIGUOUS"], self.down, self.down, self.hit)

    def test_denial_detail(self):
        e = dict(event="dispatch_denial", requestId=5, reason="SOURCE_EXPIRED", stage="MAIN")
        self.assertEqual([dict(requestId=5, reason="SOURCE_EXPIRED", stage="MAIN")],
                         analyze([], [e], {})["dispatchDenials"])


class RecordingAnalysisTest(unittest.TestCase):
    def test_callback_age_only_from_visible_applied_exposure_samples(self):
        events = [dict(event="overlay_applied", visible=True, exposureToOverlayMs=t)
                  for t in (105, 115, 182, None, -1, True)]
        events.append(dict(event="overlay_applied", visible=False, exposureToOverlayMs=999))
        data = analyze([], events, {})
        self.assertEqual(dict(samples=3, median=115, p95=182),
                         data["pipelineTimingMs"]["exposureToOverlayMs"])

    def test_raw_frame_segments_and_interruption(self):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp)
            (root / 'frames.jsonl').write_text('{"id":0}')
            self.assertEqual([{'id': 0}], read_frame_directory(root))
            (root / 'frames-0002.jsonl').write_text('{"id":2}\n{"')
            (root / 'frames-0001.jsonl').write_text('{"id":1}')
            self.assertEqual([{'id': 0}, {'id': 1}, {'id': 2}, None], read_frame_directory(root))

    def test_clock_domains_and_contact_rejections_remain_separate(self):
        frames = [dict(timestampMs=0, resultTimestampMs=100,
                       timing=dict(timeSource="CAMERA_ELAPSED_REALTIME", ageAtDecisionMs=213, sensorDeliveryMs=110)),
                  dict(timestampMs=80, resultTimestampMs=180, jpegEncodeMs=4,
                       contact=dict(state="IDLE", rejection="AMBIGUOUS_ENGAGEMENT_TIMEOUT"),
                       timing=dict(timeSource="ANALYZER_UPTIME", ageAtDecisionMs=81, sensorDeliveryMs=999))]
        data = analyze(frames, [dict(event="overlay_applied", queueToAppliedMs=5)], {})
        self.assertEqual(12.5, data["retainedResultHz"])
        self.assertEqual({"AMBIGUOUS_ENGAGEMENT_TIMEOUT": 1}, data["contactRejections"])
        for field, value in dict(ageAtDecisionMs=213, sensorDeliveryMs=110, receiptToDecisionMs=81,
                                 queueToAppliedMs=5, jpegEncodeMs=4).items():
            self.assertEqual(value, data["pipelineTimingMs"][field]["median"])

    def test_request_ids_pair_late_outcomes_and_selection_events_without_guessing(self):
        events = [
            dict(event='action_requested', requestId=1, action='TAP'),
            dict(event='action_requested', requestId=2, action='NEXT_ITEM'),
            dict(event='action_outcome', requestId=2, outcome='COMPLETED'),
            dict(event='action_outcome', requestId=1, outcome='COMPLETED'),
            dict(event='action_outcome', requestId=99, outcome='CANCELLED'),
            dict(event='action_outcome', outcome='SUBMITTED'),
            dict(event='selection_changed', kind='CHANGED', selectionId=3),
            dict(event='selection_changed', kind='UNCHANGED', selectionId=3),
            dict(event='selection_changed', kind='ACTIVATION_ACCEPTED', selectionId=3),
            dict(event='selection_changed', kind='ACTIVATION_CONFIRMED', selectionId=3),
        ]
        result = analyze([], events, {})
        self.assertEqual({'TAP': {'COMPLETED': 1}, 'NEXT_ITEM': {'COMPLETED': 1}},
                         result['commands']['outcomesByAction'])
        self.assertEqual(2, result['commands']['unpairedOutcomes'])
        self.assertEqual({'CHANGED': 1, 'UNCHANGED': 1, 'ACTIVATION_ACCEPTED': 1,
                          'ACTIVATION_CONFIRMED': 1}, result['selectionEvents'])

    def analyze(self, frames):
        return analyze(frames, [], {})

    def test_pointer_disabled_recording_retains_command_and_timing_evidence(self):
        rows = [dict(timestampMs=t, pointerEnabled=False, gesturesEnabled=True,
                     commandsAllowed=True, commandPoseReason='NONE',
                     timing={'frameToPointerMs': age})
                for t, age in [(0, 100), (50, 200), (100, 300)]]
        events = [{'event': 'action_requested', 'action': 'BACK'},
                  {'event': 'action_outcome', 'outcome': 'COMPLETED'},
                  {'event': 'action_requested', 'action': 'VOLUME_UP'},
                  {'event': 'action_outcome', 'outcome': 'SUBMITTED'}]
        result = analyze(rows, events, {})
        self.assertEqual({'BACK': 1, 'VOLUME_UP': 1}, result['commands']['requestedActions'])
        self.assertEqual({'COMPLETED': 1, 'SUBMITTED': 1}, result['commands']['outcomes'])
        self.assertEqual(3, result['commands']['pointerDisabledGestureFrames'])
        self.assertEqual(3, result['commands']['eligibleFrames'])
        self.assertEqual(100, result['durationMs'])
        self.assertEqual({'samples': 3, 'median': 200, 'p95': 300},
                         result['pipelineTimingMs']['frameToPointerMs'])
        self.assertFalse(result['segments'])

    def test_summary_excludes_invalid_timing_and_does_not_invent_completion(self):
        rows = [None] + [dict(timing={'inferenceMs': v})
                         for v in [True, -1, float('nan'), float('inf'), '10', None, 0, 10]]
        result = analyze(rows, [None, {'event': 'action_outcome', 'outcome': 'SUBMITTED'}], {})
        self.assertEqual({'samples': 2, 'median': 5, 'p95': 10},
                         result['pipelineTimingMs']['inferenceMs'])
        self.assertEqual({'SUBMITTED': 1}, result['commands']['outcomes'])
        self.assertEqual({}, result['commands']['requestedActions'])
        self.assertIsNone(result['durationMs'])
        self.assertEqual({}, result['pipelineTimingMs'].get('publishMs', {}))

    def test_partial_log_remains_analyzable_without_stitching_across_damage(self):
        import json
        rows = read_records(json.dumps(frame(0)) + '\n{"timestampMs":\n' + json.dumps(frame(66, .8)))
        self.assertEqual(1, rows.count(None))
        result = self.analyze(rows)
        self.assertEqual(2, len(result['segments']))
        self.assertEqual(1, result['unreadableFrameRecords'])

    def test_precision_recordings_include_three_modes_and_older_logs_remain_readable(self):
        old = frame(0)
        new = frame(33)
        new['comparison']['precision'] = {'x': .2, 'y': .5}
        result = self.analyze([old, new])
        self.assertEqual(2, len(result['segments']))
        self.assertNotIn('precision', result['segments']['STATIONARY'])
        self.assertEqual(1, result['segments']['STATIONARY#2']['precision']['samples'])

    def test_repeated_labels_do_not_combine_different_targets(self):
        result = self.analyze([frame(0), frame(33), frame(66, segment='TRAVEL'),
                               frame(99, .8), frame(132, .8)])
        self.assertEqual({'STATIONARY', 'TRAVEL', 'STATIONARY#2'}, set(result['segments']))
        for label in ('STATIONARY', 'STATIONARY#2'):
            self.assertEqual(0, result['segments'][label]['current']['stationaryJitterRms'])

    def test_classic_metrics_split_at_missing_samples_and_measure_reacquisition(self):
        rows = [frame(0), frame(33), frame(66), {'timestampMs': 99}, frame(132)]
        for index, x in [(0, .2), (2, .3), (4, .5)]:
            rows[index]['comparison']['classic'] = {'x': x, 'y': .5}
        result = self.analyze(rows)
        self.assertEqual(1, result['segments']['STATIONARY']['classic']['samples'])
        self.assertNotIn('classic', result['segments']['STATIONARY#2'])
        self.assertEqual(1, result['segments']['STATIONARY#3']['classic']['samples'])
        self.assertAlmostEqual(.2, result['reacquisitionMaxDiscontinuity']['classic'])

    def test_discontinuities_never_create_artificial_path_length(self):
        boundaries = [dict(timestampMs=500), dict(timestampMs=0), dict(ownerChanged=True),
                      dict(filterMode='VC49'), dict(commandOwnerId='replacement'),
                      dict(pointerAnchor='PALM'), dict(calibration='new'), dict(actionEpoch=2), dict(rotation=90)]
        for change in boundaries:
            with self.subTest(change=change):
                second = frame(33, .8)
                second.update(change)
                result = self.analyze([frame(0), second])
                self.assertEqual(2, len(result['segments']))
                self.assertTrue(all(s['current']['pathLength'] == 0 for s in result['segments'].values()))

    def test_missing_comparison_breaks_continuity(self):
        result = self.analyze([frame(0), {'timestampMs': 33, 'comparison': None}, frame(66, .8)])
        self.assertEqual(1, result['invalidOrUncomparedFrames'])
        self.assertEqual(2, len(result['segments']))

    def test_invalid_coordinates_and_time_are_excluded(self):
        for value in ({'x': True, 'y': .5}, {'x': -1, 'y': .5}, {'x': 1.1, 'y': .5},
                      {'x': 10**400, 'y': .5}):
            self.assertIsNone(point(value))
        for time in (None, True, '33', float('nan'), -1, 10**400):
            with self.subTest(time=time):
                result = self.analyze([frame(time)])
                self.assertEqual(1, result['invalidOrUncomparedFrames'])
                self.assertFalse(result['segments'])

    def test_structured_labels_do_not_abort_analysis_of_other_frames(self):
        result = self.analyze([frame(0, segment=[], pointerRejection={}), frame(33)])
        self.assertEqual({'UNLABELLED', 'STATIONARY'}, set(result['segments']))
        self.assertEqual({'UNKNOWN': 2}, result['rejections'])

    def test_same_owner_reacquisition_is_measured_across_a_dropout(self):
        result = self.analyze([frame(0, commandOwnerId='a', actionEpoch=1),
                               {'timestampMs': 33, 'commandOwnerId': None, 'actionEpoch': 2},
                               frame(66, .3, commandOwnerId='a', actionEpoch=2)])
        self.assertAlmostEqual(.1, result['reacquisitionMaxDiscontinuity']['current'])

    def test_changed_anchor_during_dropout_is_not_reacquisition(self):
        rows = [frame(0, pointerAnchor='PALM'), {'timestampMs': 33},
                frame(66, .8, pointerAnchor='INDEX_FINGERTIP')]
        self.assertIsNone(self.analyze(rows)['reacquisitionMaxDiscontinuity']['current'])

    def test_owner_change_during_dropout_is_not_reacquisition(self):
        result = self.analyze([frame(0, commandOwnerId='a'),
                               {'timestampMs': 33, 'ownerChanged': True},
                               frame(66, .8, commandOwnerId='b')])
        self.assertIsNone(result['reacquisitionMaxDiscontinuity']['current'])


if __name__ == '__main__':
    unittest.main()


class RecordingCadenceTest(unittest.TestCase):
    def test_stalls_count_but_damage_and_clock_resets_do_not_bridge(self):
        def sample(t):
            return dict(timestampMs=t, resultTimestampMs=t, timing={})
        rows = [sample(0), sample(50), sample(250), None, sample(5000),
                sample(5000), sample(50), sample(150)]
        data = analyze(rows, [], {})
        self.assertEqual(3, data['retainedFrameIntervals'])
        self.assertAlmostEqual(3000 / 350, data['retainedFrameHz'])
        self.assertEqual(200, data['maximumFrameGapMs'])
        self.assertEqual(data['retainedFrameHz'], data['retainedResultHz'])

    def test_damage_interrupts_visibility_and_rate(self):
        data = analyze([frame(0, cursorVisible=True), None, frame(500, cursorVisible=False)], [], {})
        self.assertEqual(0, data['pointerVisibilityInterruptions'])
        self.assertIsNone(data['retainedFrameHz'])
        self.assertIsNone(data['retainedResultHz'])

    def test_result_rate_skips_frames_without_results(self):
        rows = [dict(timestampMs=t, resultTimestampMs=r, timing={})
                for t, r in [(0, 0), (50, None), (100, 100)]]
        data = analyze(rows, [], {})
        self.assertEqual(20, data['retainedFrameHz'])
        self.assertEqual(10, data['retainedResultHz'])

    def test_mixed_pointer_clocks_have_no_pooled_percentiles(self):
        rows = [dict(timing=dict(timeSource=source, frameToPointerMs=value)) for source, value in
                [('CAMERA_ELAPSED_REALTIME', 140), ('ANALYZER_UPTIME', 20), (None, 90)]]
        data = analyze(rows, [], {})
        self.assertNotIn('frameToPointerMs', data['pipelineTimingMs'])
        self.assertEqual({'CAMERA_ELAPSED_REALTIME': 140, 'ANALYZER_UPTIME': 20, 'UNKNOWN': 90},
                         {k: v['median'] for k, v in data['frameToPointerMsByClock'].items()})
