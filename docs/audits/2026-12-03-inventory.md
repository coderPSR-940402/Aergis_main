# Aergis audit inventory

This ledger covers the 390 tracked paths at `67c0a78540de7cdfc3db4b875e21cba40423a55a`. File counts exclude generated artifacts. The checks parsed every tracked XML and Python file. The Kotlin index below scans declarations and identifiers across production and test source. A reference can appear in a comment or share a name with another type. A blank reference list can occur for reflection, Compose entry points or indirect tests. Use the audit report for the paths traced by hand and the executable checks.

| Area | Tracked paths |
|---|---:|
| GitHub workflows and guidelines | 6 |
| Build, signing and repository configuration | 16 |
| Product documentation, evidence and plans | 52 |
| Android resources and manifest | 13 |
| Production Kotlin | 146 |
| Kotlin tests | 138 |
| Host tooling, fixtures and tests | 19 |

## Production source index

| File under app/src/main/java/com/airgesture/control | Other production files referencing a declared type or file symbol | Test files referencing a symbol |
|---|---|---|
| `AccessibleNavigation.kt` | AirAccessibilityService | AccessibleNavigationTest |
| `AccessibleRange.kt` | ScreenTargetNavigator | AccessibleRangeTest |
| `AccessibleScroll.kt` | AirAccessibilityService | AccessibleScrollTest |
| `ActionDispatchGate.kt` | AirAccessibilityService | ActionDispatchGateTest, AirAccessibilityServiceDispatchTest, IndependentInputTest |
| `ActionFeedback.kt` | ActionFeedbackOverlay, ActionFeedbackText, AergisDevLoop, AirAccessibilityService, AirRuntime, AppSearchActivity, BoundedGestureDispatcher, DevLoopReplay, DevLoopSession, GestureRecognitionEngine, PlatformActions, PrecisionDragController | ActionFeedbackOverlayTest, ActionFeedbackTest, AergisDevLoopTest, AirAccessibilityServiceDispatchTest, AirRuntimeTest, BoundedGestureDispatcherTest, DevLoopCapturedReplayTest, DevLoopReplayTest, DevLoopWorkerTest, HeldPointerTouch, LiveActionDiagnosticsTest, LiveDevLoopRuntimeTest, PlatformActionsTest, PrecisionDragControllerTest, NativeProductUiTest |
| `ActionFeedbackOverlay.kt` | AirAccessibilityService | ActionFeedbackOverlayTest |
| `ActionFeedbackText.kt` | — | — |
| `ActionMappingStore.kt` | AirAccessibilityService, AirRuntime, GestureCaptureService, GestureInterpreter, GestureRecognitionEngine, MainActivity, TouchFreeNavigationPreset, MotionDirectionBindings | AirAccessibilityServiceDispatchTest, ArmedMotionBindingTest, CalibrationEngineIntegrationTest, GestureMappingPersistenceTest, TouchFreeNavigationPresetTest, MotionDirectionBindingsUiTest, RefinedProductUiTest |
| `AergisDevLoop.kt` | AirAccessibilityService, AirRuntime, DevLoopSession, DevLoopSnapshotProvider, GestureCaptureService, GestureRecognitionEngine, MainActivity | AergisDevLoopTest, AirAccessibilityServiceDispatchTest, CalibrationEngineIntegrationTest, LiveActionDiagnosticsTest |
| `AirAccessibilityService.kt` | GestureCaptureService, GestureRecognitionEngine, MainActivity, TestingToolsCard | AirAccessibilityServiceDispatchTest, AirAccessibilityServicePointerUpdateTest, CalibrationEngineIntegrationTest, DiagnosticShareRecoveryTest, LiveActionDiagnosticsTest, PracticeEngineIntegrationTest |
| `AirAction.kt` | AccessibleNavigation, ActionDispatchGate, ActionFeedback, ActionMappingStore, AirAccessibilityService, AirRuntime, AppSearchActivity, DragActionArbitration, GestureActionPolicy, GestureInterpreter, GestureRecognitionEngine, GestureTransactionStateMachine, GuidedControlsPreset, InputChannelPolicy, LandmarkGestureRecognizer, MainActivity, PlatformActions, RegisteredGesture, SafetyPolicies, ScanConfirmationTracker, ScreenTargetNavigator, TouchFreeNavigationPreset, PracticeSession, ActionMappingPicker, GuidedControlsPanel, MotionDirectionBindings, ProductScreens | AccessibleNavigationTest, ActionDispatchGateTest, ActionFeedbackOverlayTest, ActionFeedbackTest, AirAccessibilityServiceDispatchTest, ArmedMotionBindingTest, BoundedGestureDispatcherTest, BoundedGesturePolicyTest, CalibrationEngineIntegrationTest, ClassifierGeometryInterruptionTest, ClassifierOccurrenceRegressionTest, DiagnosticShareRecoveryTest, DragActionArbitrationTest, GestureFirstContractTest, GestureMappingPersistenceTest, GestureTransactionStateMachineTest, GestureTuningTest, GuidedControlsPresetTest, IndependentInputTest, LiveActionDiagnosticsTest, PlatformActionsTest, PointerContinuityTest, RegisteredGestureTest, SafetyPoliciesTest, ScanConfirmationTrackerTest, ScreenTargetNavigatorTest, TouchFreeNavigationPresetTest, GesturePipelineTest, MotionDirectionBindingsUiTest, NativeProductUiTest, RefinedProductUiTest |
| `AirRuntime.kt` | ActionMappingStore, AirAccessibilityService, AppSearchActivity, CameraFrameInput, DiagnosticFrameData, GestureCaptureService, GestureRecognitionEngine, MainActivity, PlatformActions, PointerCalibrationStore, SemanticScanSettings, TestingTools, TestingToolsCard, GazeLab, GazeLabActivity, PracticeRuntime, AergisShell, CalibrationPreview, ControlScreen, GuidedControlsPanel, HomeUiState, PracticeExperiments, ProductScreens, ProductSession | AirAccessibilityServiceDispatchTest, AirAccessibilityServicePointerUpdateTest, AirRuntimeTest, ArmedMotionBindingTest, CalibrationEngineIntegrationTest, CameraFrameInputTest, DeferredCameraConversionTest, DiagnosticShareRecoveryTest, GazeLabActivityTest, GestureCaptureLifecycleTest, GestureCaptureServiceRestartTest, GestureMappingPersistenceTest, GuidedCalibrationFlowTest, LiveActionDiagnosticsTest, PartialHandFallbackIntegrationTest, PlatformActionsTest, PracticeEngineIntegrationTest, TestingToolsRegressionTest, HomeUiStateTest, NativeProductUiTest, ProductSessionTest, RefinedProductUiTest |
| `AppSearchActivity.kt` | AirAccessibilityService, PlatformActions | AirAccessibilityServiceDispatchTest |
| `BoundedGestureDispatcher.kt` | AirAccessibilityService | BoundedGestureDispatcherTest |
| `CameraClock.kt` | GestureRecognitionEngine, TestingTools | CameraClockTest |
| `CameraCoordinateTransform.kt` | DiagnosticFrameData, GestureRecognitionEngine, GazeLab, PracticeVision | CameraCoordinateTransformTest, AspectCorrectPinchTest |
| `CameraFrameInput.kt` | DiagnosticFrameData, GestureCaptureService, GestureRecognitionEngine, TestingTools, GazeLab, PracticeVision | CalibrationEngineIntegrationTest, CameraFrameInputTest, DeferredCameraConversionTest, GazeLabActivityTest, GestureCaptureLifecycleTest, PartialHandFallbackIntegrationTest |
| `CameraLatencyPolicy.kt` | GestureCaptureService | CameraLatencyPolicyTest |
| `ClassicPointerMotionFilter.kt` | PointerLineageComparison | ClassicPointerMotionFilterTest |
| `CommandTrackingEligibility.kt` | GestureRecognitionEngine | ClassifierGeometryInterruptionTest, CommandTrackingEligibilityTest |
| `ControlHandPreference.kt` | ActionMappingStore, AirRuntime, ControlHandSelector, GestureRecognitionEngine, HandOwnershipTracker, MainActivity, PointerCalibrationStore, PointerHandFallback, PracticeVision | CalibrationEngineIntegrationTest, ControlHandPreferenceTest, HandOwnershipScenarioTest, HandOwnershipTrackerTest, LiveCalibrationStoreTest, PartialHandFallbackIntegrationTest, PointerContinuityTest |
| `ControlHandSelector.kt` | MainActivity | — |
| `DevLoopReplay.kt` | — | DevLoopCapturedReplayTest, DevLoopReplayTest |
| `DevLoopSession.kt` | DevLoopReplay, DevLoopWorker | LiveDevLoopRuntimeTest |
| `DevLoopSnapshotProvider.kt` | — | — |
| `DevLoopWorker.kt` | AergisDevLoop | DevLoopWorkerTest |
| `DiagnosticActionSummary.kt` | DiagnosticSession | DiagnosticActionSummaryTest |
| `DiagnosticCameraImage.kt` | TestingTools, TrackingMirrorOverlay, TrackingMirrorView | TestingToolsRegressionTest |
| `DiagnosticFrameData.kt` | AirAccessibilityService, GestureRecognitionEngine, TestingTools | — |
| `DiagnosticReport.kt` | DiagnosticSession | — |
| `DiagnosticSession.kt` | MainActivity, RecordingLibrary, TestingTools, TestingToolsCard | TestingToolsRegressionTest |
| `DirectMotionController.kt` | ActionMappingStore, GestureRecognitionEngine, MotionDirectionBindings | ArmedMotionBindingTest, DirectMotionControllerTest, MotionDirectionBindingsUiTest |
| `DragActionArbitration.kt` | AirAccessibilityService | DragActionArbitrationTest |
| `FingertipPatchTracker.kt` | GestureRecognitionEngine, PracticeVision | FingertipPatchTrackerTest |
| `FrameAdmissionPolicy.kt` | GestureRecognitionEngine | FrameAdmissionPolicyTest |
| `FrameBufferPool.kt` | CameraFrameInput | CalibrationEngineIntegrationTest, FrameBufferPoolTest, GestureCaptureLifecycleTest |
| `GestureActionPolicy.kt` | ActionMappingStore, GestureRecognitionEngine, GuidedControlsPreset, MainActivity, ActionMappingPicker | BoundedGesturePolicyTest, GestureFirstContractTest, GestureMappingPersistenceTest, GestureTuningTest, IndependentInputTest, TouchFreeNavigationPresetTest, GesturePipelineTest |
| `GestureCaptureService.kt` | AirAccessibilityService, MainActivity, GazeLabActivity | GestureCaptureLifecycleTest, GestureCaptureServiceRestartTest |
| `GestureInterpreter.kt` | DevLoopSession, GestureRecognitionEngine | GestureInterpreterRecoveryTest, GestureInterpreterSafetyTest, GestureInterpreterThumbMiddleTest, GestureMappingPersistenceTest, PartialHandFallbackIntegrationTest, PinchTapDeliveryTest, PointerAuthorityRegressionTest, PointerContinuityTest, PointerLineageBenchmarkTest, PrecisionPointerFilterTest, ForeshortenedPinchRegressionTest, PartialPinchEvidenceTest, ProjectedPinchContactTest |
| `GestureLandmarkRequirements.kt` | LandmarkGestureRecognizer, PoseGeometryEvidence | — |
| `GestureRecognitionEngine.kt` | GestureCaptureService | CalibrationEngineIntegrationTest, GestureCaptureLifecycleTest, PartialHandFallbackIntegrationTest, PracticeEngineIntegrationTest |
| `GestureTransactionStateMachine.kt` | GestureRecognitionEngine | CalibrationEngineIntegrationTest, ClassifierGeometryInterruptionTest, ClassifierOccurrenceRegressionTest, GestureTransactionStateMachineTest, GestureTuningTest, RegisteredGestureTest |
| `GestureTuning.kt` | ActionMappingStore, AirAccessibilityService, GestureRecognitionEngine, GestureTransactionStateMachine, ActionMappingPicker | AirAccessibilityServiceDispatchTest, ClassifierOccurrenceRegressionTest, GestureMappingPersistenceTest, GestureTuningTest, TouchFreeNavigationPresetTest, NativeProductUiTest |
| `GuidedControlsPreset.kt` | GuidedControlsPanel | GuidedControlsPresetTest |
| `HandInferencePolicy.kt` | GestureRecognitionEngine | HandInferencePolicyTest |
| `HandModelBundle.kt` | GestureRecognitionEngine | HandModelBundleTest |
| `HandOwnershipTracker.kt` | GestureRecognitionEngine, PracticeVision | HandOwnershipScenarioTest, HandOwnershipTrackerTest |
| `InputChannelPolicy.kt` | ActionDispatchGate, AirAccessibilityService, GestureRecognitionEngine, ScanConfirmationTracker | IndependentInputTest, ScanConfirmationTrackerTest |
| `LandmarkGestureRecognizer.kt` | GestureRecognitionEngine | FingerGunTest, LandmarkGestureRecognizerTest |
| `LandmarkOnlyGestureResult.kt` | GestureRecognitionEngine | LandmarkOnlyGestureResultTest |
| `LatestFrameProcessor.kt` | GestureCaptureService | DeferredCameraConversionTest, GestureCaptureLifecycleTest, LatestFrameProcessorTest |
| `LiveDiagnosticBuffer.kt` | DevLoopReplay, DevLoopSession, LiveDiagnostics | AergisDevLoopTest, LiveActionDiagnosticsTest, LiveDevLoopRuntimeTest, LiveDiagnosticBufferTest, LiveDiagnosticsTest |
| `LiveDiagnosticEvent.kt` | AergisDevLoop, DevLoopReplay, DevLoopSession, GestureRecognitionEngine, LiveDiagnosticBuffer, LiveDiagnosticRelay, LiveDiagnosticStore, LiveDiagnostics | AergisDevLoopTest, DevLoopReplayTest, LiveActionDiagnosticsTest, LiveDevLoopRuntimeTest, LiveDiagnosticBufferTest, LiveDiagnosticStoreTest, LiveDiagnosticsTest |
| `LiveDiagnosticRelay.kt` | DevLoopSession | LiveDiagnosticsTest |
| `LiveDiagnosticStore.kt` | DevLoopSession | LiveDiagnosticStoreTest |
| `LiveDiagnostics.kt` | AergisDevLoop, DevLoopReplay, DevLoopSession | AergisDevLoopTest, LiveActionDiagnosticsTest, LiveDevLoopRuntimeTest, LiveDiagnosticsTest |
| `LiveInteractionTransaction.kt` | AergisDevLoop, DevLoopReplay, DevLoopSession, LiveDiagnostics | DevLoopReplayTest, LiveDevLoopRuntimeTest, LiveDiagnosticsTest, LiveInteractionTransactionTest |
| `LivePointerMapper.kt` | GestureRecognitionEngine, GazeLabActivity | CalibrationReachRegressionTest, PointerRecoveryRegressionTest |
| `MainActivity.kt` | GestureCaptureService, PlatformActions | AirAccessibilityServiceDispatchTest, DiagnosticShareRecoveryTest, GestureCaptureServiceRestartTest, GuidedCalibrationFlowTest, PracticeEngineIntegrationTest, SafetyPoliciesTest, RefinedProductUiTest |
| `OwnedGestureEvidenceSelector.kt` | GestureRecognitionEngine | LandmarkOnlyGestureResultTest, OwnedGestureEvidenceSelectorTest |
| `PalmRelativeTipFallback.kt` | GestureRecognitionEngine | PalmRelativeTipFallbackTest |
| `PipelineMetrics.kt` | GestureCaptureService, GestureRecognitionEngine | CalibrationEngineIntegrationTest, PipelineMetricsTest |
| `PlatformActions.kt` | AirAccessibilityService | PlatformActionsTest |
| `PointerAnchor.kt` | ActionMappingStore, AirRuntime, GestureInterpreter, GestureRecognitionEngine, MainActivity, PointerCalibrationStore | CalibrationEngineIntegrationTest |
| `PointerCalibrationProfile.kt` | DiagnosticCameraImage, GestureRecognitionEngine, LivePointerMapper, MainActivity, PointerCalibrationProfileCodec, PointerCalibrationSession, PointerCalibrationStore, PointerCoordinateMapper, TestingTools, TrackingMirrorView, CalibrationPreview | CalibrationEngineIntegrationTest, CalibrationReachRegressionTest, CameraCoordinateTransformTest, GuidedCalibrationFlowTest, LiveCalibrationStoreTest, PointerCalibrationTest, PointerCoordinateMapperTest, PointerMappingComparisonTest, PointerRecoveryRegressionTest, TestingToolsRegressionTest |
| `PointerCalibrationProfileCodec.kt` | DiagnosticFrameData, PointerCalibrationStore, TestingTools | CalibrationEngineIntegrationTest, CalibrationReachRegressionTest, PointerCalibrationTest |
| `PointerCalibrationSession.kt` | MainActivity | CalibrationEngineIntegrationTest, CalibrationReachRegressionTest, GuidedCalibrationFlowTest, PointerCalibrationTest |
| `PointerCalibrationStore.kt` | DiagnosticFrameData, GestureRecognitionEngine, MainActivity, TestingTools, GazeLabActivity | CalibrationEngineIntegrationTest, GuidedCalibrationFlowTest, LiveCalibrationStoreTest |
| `PointerCoordinateMapper.kt` | AirAccessibilityService, CameraCoordinateTransform, DiagnosticSession, GestureRecognitionEngine, LivePointerMapper, PointerLineageComparison, PointerMappingComparison, PointerOverlay, PointerPinchController, PointerReplayBenchmark, PointerVisibilityGrace, PrecisionDragController, PrecisionPointerFilter, GazeAimAssist, GazeAimComparison, GazeLab, GazeLabActivity, LiveGazeSignal, CalibrationPreview | AirAccessibilityServiceDispatchTest, CalibrationEngineIntegrationTest, CalibrationReachRegressionTest, CameraCoordinateTransformTest, GazeAimAssistTest, GazeAimComparisonTest, HeldPointerTouch, LiveGazeSignalTest, PointerCoordinateMapperTest, PointerCursorAppearanceTest, PointerLineageBenchmarkTest, PointerMappingComparisonTest, PointerPinchControllerTest, PointerRecoveryRegressionTest, PointerReplayBenchmarkTest, PrecisionDragControllerTest, PrecisionPointerFilterTest |
| `PointerHandFallback.kt` | GestureRecognitionEngine | PointerContinuityTest |
| `PointerLineageComparison.kt` | DiagnosticSession, GestureRecognitionEngine, MainActivity, TestingTools, TestingToolsCard | CalibrationEngineIntegrationTest, ClassicPointerMotionFilterTest, PartialHandFallbackIntegrationTest, PointerLineageBenchmarkTest |
| `PointerMappingComparison.kt` | — | PointerMappingComparisonTest, PointerReplayEvidenceTest |
| `PointerOverlay.kt` | AirAccessibilityService | AirAccessibilityServiceDispatchTest, AirAccessibilityServicePointerUpdateTest, PointerCursorAppearanceTest |
| `PointerPinchController.kt` | AirAccessibilityService, AirRuntime, GestureRecognitionEngine | CalibrationEngineIntegrationTest, PartialHandFallbackIntegrationTest, PointerPinchControllerTest, PrecisionMotionNoiseTest |
| `PointerReplayBenchmark.kt` | PointerMappingComparison, PointerReplayEvidence | PointerMappingComparisonTest, PointerReplayBenchmarkTest, PointerReplayEvidenceTest |
| `PointerReplayEvidence.kt` | — | PointerReplayEvidenceTest |
| `PointerTrackingPolicy.kt` | GestureRecognitionEngine | DiagnosticShareRecoveryTest, PointerContinuityTest |
| `PointerViewport.kt` | PointerOverlay | PointerViewportTest |
| `PointerVisibilityGrace.kt` | GestureRecognitionEngine | CalibrationReachRegressionTest, PointerLineageBenchmarkTest, PointerRecoveryRegressionTest |
| `PrecisionDragController.kt` | AirAccessibilityService | PrecisionDragControllerTest |
| `PrecisionPointerFilter.kt` | PointerLineageComparison, GazeLabActivity | PointerRecoveryRegressionTest, PrecisionMotionNoiseTest, PrecisionPointerFilterCadenceTest, PrecisionPointerFilterTest, PrecisionPointerNoisyAimTest |
| `RecordingLibrary.kt` | TestingTools | TestingToolsRegressionTest |
| `RegisteredGesture.kt` | ActionMappingStore, AirAccessibilityService, GestureActionPolicy, GestureInterpreter, GestureLandmarkRequirements, GestureRecognitionEngine, GuidedControlsPreset, LandmarkGestureRecognizer, MainActivity, SupplementalGestureDetector, TouchFreeNavigationPreset, PoseGeometryEvidence, ActionMappingPicker, AergisInstruments, GestureLabels, GuidedControlsPanel, ProductScreens, RefinedProductComponents | ArmedMotionBindingTest, BoundedGesturePolicyTest, CalibrationEngineIntegrationTest, FingerGunTest, GestureFirstContractTest, GestureMappingPersistenceTest, GestureVisibilityTest, GuidedControlsPresetTest, LandmarkGestureRecognizerTest, RegisteredGestureTest, SupplementalGestureDetectorTest, TouchFreeNavigationPresetTest, GestureLabelsTest, NativeProductUiTest, RefinedProductUiTest |
| `RuntimeModels.kt` | AirRuntime, MainActivity | SessionStartPolicyTest |
| `SafetyPolicies.kt` | ActionDispatchGate, AirAccessibilityService, AirRuntime, FrameAdmissionPolicy, GestureCaptureService, GestureRecognitionEngine, HandInferencePolicy, MainActivity, PlatformActions, PointerTrackingPolicy, GazeLabActivity, PracticeRuntime, AergisShell, CalibrationPreview, ControlScreen, GuidedControlsPanel, HomeUiState, ProductScreens, ProductSession | ActionDispatchGateTest, AirAccessibilityServiceDispatchTest, AirAccessibilityServicePointerUpdateTest, AirRuntimeTest, CalibrationEngineIntegrationTest, CameraFrameInputTest, DiagnosticShareRecoveryTest, FrameAdmissionPolicyTest, GazeLabActivityTest, GestureCaptureLifecycleTest, GestureCaptureServiceRestartTest, GuidedCalibrationFlowTest, HandInferencePolicyTest, IndependentInputTest, LiveActionDiagnosticsTest, PartialHandFallbackIntegrationTest, PointerContinuityTest, PracticeEngineIntegrationTest, SafetyPoliciesTest, HomeUiStateTest, NativeProductUiTest, ProductSessionTest, RefinedProductUiTest |
| `ScanConfirmationTracker.kt` | AirAccessibilityService, GestureRecognitionEngine, ScreenTargetNavigator | ScanConfirmationTrackerTest |
| `ScreenSelectionState.kt` | ScreenTargetNavigator | AuditRegressionTest, ScreenSelectionStateTest |
| `ScreenTargetKey.kt` | ScreenTargetNavigator | AuditRegressionTest |
| `ScreenTargetNavigator.kt` | AirAccessibilityService | AirAccessibilityServiceDispatchTest, ScreenTargetNavigatorTest |
| `SemanticScanSettings.kt` | AirAccessibilityService | — |
| `StaticPoseConfirmation.kt` | GestureRecognitionEngine | StaticPoseConfirmationTest |
| `SupplementalGestureDetector.kt` | GestureRecognitionEngine, PracticeSession | GestureVisibilityTest, SupplementalGestureDetectorTest |
| `TargetHighlightOverlay.kt` | AirAccessibilityService, ScreenTargetNavigator | AirAccessibilityServiceDispatchTest, ScreenTargetNavigatorTest, TargetHighlightOverlayTest |
| `TestingTools.kt` | AirAccessibilityService, AirRuntime, DiagnosticFrameData, GestureCaptureService, GestureRecognitionEngine, MainActivity, TestingToolsCard, TrackingMirrorOverlay, TrackingMirrorView | CalibrationEngineIntegrationTest, PartialHandFallbackIntegrationTest, TestingToolsRegressionTest, TrackingMirrorViewTest |
| `TestingToolsCard.kt` | MainActivity | — |
| `TouchFreeCalibration.kt` | AirRuntime, GestureRecognitionEngine, MainActivity, GazeLabActivity | GuidedCalibrationFlowTest, TouchFreeCalibrationTest |
| `TouchFreeNavigationPreset.kt` | MainActivity | TouchFreeNavigationPresetTest |
| `TrackingFrameRate.kt` | GestureCaptureService | TrackingFrameRateTest |
| `TrackingMirrorOverlay.kt` | AirAccessibilityService | — |
| `TrackingMirrorView.kt` | TrackingMirrorOverlay | TrackingMirrorViewTest |
| `Vc49PointerMotionFilter.kt` | PointerLineageComparison | Vc49PointerMotionFilterTest |
| `VisionResultFreshnessPolicy.kt` | AirRuntime, FrameAdmissionPolicy, GestureRecognitionEngine, ScanConfirmationTracker, StaticPoseConfirmation, GazeLabActivity, PracticeSession, PracticeVision | AirRuntimeTest, VisionResultFreshnessPolicyTest |
| `VisionRetryPolicy.kt` | GestureRecognitionEngine | VisionRetryPolicyTest |
| `Yuv420Pixels.kt` | CameraFrameInput | Yuv420PixelsTest |
| `filtering/AdaptiveKalmanFilter.kt` | GestureInterpreter | AdaptiveKalmanFilterTest |
| `filtering/KinematicValidator.kt` | AergisDevLoop, GestureInterpreter, GestureRecognitionEngine, PalmRelativeTipFallback, PointerAnchor, SupplementalGestureDetector, PoseGeometryEvidence | GestureInterpreterRecoveryTest, GestureInterpreterSafetyTest, PointerContinuityTest, AspectCorrectPinchTest, ForeshortenedPinchRegressionTest, PartialPinchEvidenceTest, PoseGeometryEvidenceTest, ProjectedPinchContactTest, GesturePipelineTest, ThumbMiddleClickTest |
| `filtering/LandmarkSmoother2D.kt` | GestureInterpreter | — |
| `filtering/LowPassFilter.kt` | OneEuroFilter | LowPassFilterTest |
| `filtering/OneEuroFilter.kt` | LandmarkSmoother2D | OneEuroFilterTest |
| `filtering/Point3D.kt` | AergisDevLoop, CameraCoordinateTransform, DiagnosticFrameData, DirectMotionController, GestureInterpreter, GestureRecognitionEngine, LandmarkGestureRecognizer, PalmRelativeTipFallback, PointerAnchor, PointerHandFallback, SupplementalGestureDetector, TestingTools, AdaptiveKalmanFilter, KinematicValidator, PoseGeometryEvidence, GazeFaceGeometry, SwipeGestureEngine, PracticeSession, PracticeTeaching, PracticeVision | DirectMotionControllerTest, FingerGunTest, GestureInterpreterRecoveryTest, GestureInterpreterSafetyTest, GestureInterpreterTest, GestureInterpreterThumbMiddleTest, GestureVisibilityTest, LandmarkGestureRecognizerTest, PalmRelativeTipFallbackTest, PinchTapDeliveryTest, PointerAuthorityRegressionTest, PointerContinuityTest, PointerLineageBenchmarkTest, PointerRecoveryRegressionTest, PracticeExperimentsTest, PrecisionPointerFilterTest, SupplementalGestureDetectorTest, TrackingMirrorViewTest, AdaptiveKalmanFilterTest, AspectCorrectPinchTest, ForeshortenedPinchRegressionTest, PartialPinchEvidenceTest, PoseGeometryEvidenceTest, ProjectedPinchContactTest, GesturePipelineTest, ThumbMiddleClickTest |
| `filtering/PoseGeometryEvidence.kt` | AirRuntime, CommandTrackingEligibility, GestureInterpreter, GestureRecognitionEngine | AirRuntimeTest, ClassifierGeometryInterruptionTest, CommandTrackingEligibilityTest, GestureVisibilityTest, PointerRecoveryRegressionTest, AspectCorrectPinchTest, ForeshortenedPinchRegressionTest, PartialPinchEvidenceTest, PoseGeometryEvidenceTest |
| `gaze/GazeAimAssist.kt` | GestureRecognitionEngine, GazeAimComparison, GazeLab, GazeValidation | GazeAimAssistTest |
| `gaze/GazeAimComparison.kt` | GazeLabActivity | GazeAimComparisonTest |
| `gaze/GazeCalibration.kt` | GazeCapturePolicy, GazeFaceGeometry, GazeLab, GazeLabActivity | GazeCalibrationTest, GazeLabActivityTest, PartialHandFallbackIntegrationTest |
| `gaze/GazeCapturePolicy.kt` | GazeLabActivity | GazeCapturePolicyTest |
| `gaze/GazeDisplay.kt` | GestureCaptureService, GestureRecognitionEngine, MainActivity, GazeAimAssist, GazeAimComparison, GazeLab, GazeLabActivity, GazeValidation, LiveGazeSignal | GazeAimAssistTest, GazeAimComparisonTest, GazeLabActivityTest, GazeValidationTest, LiveGazeSignalTest, PartialHandFallbackIntegrationTest |
| `gaze/GazeFaceGeometry.kt` | GazeLab | — |
| `gaze/GazeLab.kt` | GestureCaptureService, GestureRecognitionEngine, MainActivity, GazeCapturePolicy, GazeFaceGeometry, GazeLabActivity | GazeCapturePolicyTest, GazeLabActivityTest, PartialHandFallbackIntegrationTest |
| `gaze/GazeLabActivity.kt` | MainActivity | GazeLabActivityTest |
| `gaze/GazeSampleClock.kt` | GazeLab | AuditRegressionTest |
| `gaze/GazeValidation.kt` | GazeLabActivity | GazeValidationTest |
| `gaze/LiveGazeSignal.kt` | GazeAimComparison, GazeLab | LiveGazeSignalTest |
| `pointer/ClickHysteresisStateMachine.kt` | GestureInterpreter, GestureRecognitionEngine, TouchFreeCalibration | PointerRecoveryRegressionTest, BoundedPinchContractTest, GesturePipelineTest, PinchConfirmationReplayTest, ThumbMiddleClickTest |
| `pointer/SwipeGestureEngine.kt` | GestureInterpreter | GestureInterpreterTest, GestureInterpreterThumbMiddleTest, PointerContinuityTest, GesturePipelineTest |
| `practice/PracticeRuntime.kt` | GestureRecognitionEngine, PracticeVision, PracticeExperiments | PracticeEngineIntegrationTest |
| `practice/PracticeSession.kt` | PracticeRuntime, PracticeTeaching, PracticeVision, PracticeExperiments | PracticeEngineIntegrationTest, PracticeExperimentsTest |
| `practice/PracticeSwitch.kt` | PracticeExperiments | PracticeExperimentsTest |
| `practice/PracticeTeaching.kt` | PracticeSession, PracticeExperiments | — |
| `practice/PracticeVision.kt` | GestureRecognitionEngine | — |
| `ui/ActionMappingPicker.kt` | MainActivity | NativeProductUiTest |
| `ui/AergisComponents.kt` | — | — |
| `ui/AergisIcons.kt` | AergisComponents, PracticeExperiments, ProductNavigation, ProductScreens, RefinedProductComponents | — |
| `ui/AergisInstruments.kt` | — | — |
| `ui/AergisShell.kt` | MainActivity | NativeProductUiTest, RefinedProductUiTest |
| `ui/AergisTheme.kt` | AppSearchActivity, MainActivity, TestingToolsCard, GazeLabActivity, ActionMappingPicker, AergisComponents, AergisIcons, AergisInstruments, AergisShell, CalibrationPreview, ControlScreen, GuidedControlsPanel, MotionDirectionBindings, PracticeExperiments, ProductScreens, RefinedProductComponents | MotionDirectionBindingsUiTest, NativeProductUiTest, RefinedProductUiTest |
| `ui/CalibrationPreview.kt` | MainActivity, ProductScreens | — |
| `ui/ControlScreen.kt` | MainActivity | RefinedProductUiTest |
| `ui/GestureLabels.kt` | — | — |
| `ui/GuidedControlsPanel.kt` | MainActivity | NativeProductUiTest |
| `ui/HomeUiState.kt` | MainActivity, ControlScreen | HomeUiStateTest |
| `ui/MotionDirectionBindings.kt` | MainActivity | MotionDirectionBindingsUiTest |
| `ui/PracticeExperiments.kt` | MainActivity | — |
| `ui/ProductNavigation.kt` | MainActivity, AergisShell, ControlScreen, ProductScreens, RefinedProductComponents | AergisDestinationTest, NativeProductUiTest, ProductNavigationTest, RefinedProductUiTest |
| `ui/ProductScreens.kt` | — | — |
| `ui/ProductSession.kt` | MainActivity, ControlScreen, RefinedProductComponents | ProductSessionTest, RefinedProductUiTest |
| `ui/RefinedProductComponents.kt` | — | — |

## GitHub workflows and guidelines

- `.github/pull_request_template.md`
- `.github/skills/github-app-auditor/SKILL.md`
- `.github/workflows/ci.yml`
- `.github/workflows/codeql.yml`
- `.github/workflows/dependency-verification.yml`
- `.github/workflows/production-release.yml`

## Build, signing and repository configuration

- `.gitignore`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `app/src/test/resources/devloop/synthetic-contract.json`
- `app/src/test/resources/recordings/pinch-20261030-105s.csv`
- `baseline.properties`
- `build.gradle.kts`
- `ci/aergis-preview.keystore`
- `ci/preview-certificate.sha256`
- `gradle.properties`
- `gradle/verification-metadata.xml`
- `gradle/wrapper/gradle-wrapper.jar`
- `gradle/wrapper/gradle-wrapper.properties`
- `gradlew`
- `gradlew.bat`
- `settings.gradle.kts`

## Product documentation, evidence and plans

- `AGENTS.md`
- `DEVELOPMENT_STATUS.md`
- `README.md`
- `docs/ANALYZER_HANDOFF_REVIEW.md`
- `docs/Aergis_Gaze_Lab_Gesture_Accessibility_Deep_Dive.md`
- `docs/BENCHMARK_SPEC.md`
- `docs/CAPABILITY_MATRIX.md`
- `docs/EVIDENCE_LEDGER.md`
- `docs/GUIDED_CALIBRATION_DEVICE_CHECK.md`
- `docs/PHASE0_BASELINE.md`
- `docs/PHYSICAL_DEVICE_FALSE_POSITIVE_CAMPAIGN.md`
- `docs/PRODUCTION_RELEASES.md`
- `docs/REPOSITORY_FOLLOW_UP_2026-11-15.md`
- `docs/aergis-devloop.md`
- `docs/audits/2026-10-28-touch-free-review.md`
- `docs/audits/2026-10-29-independent-click-selection.md`
- `docs/audits/2026-10-30-pinch-latency-recovery.md`
- `docs/audits/2026-10-30-pointer-continuity.md`
- `docs/audits/2026-11-11-palm-relative-recovery.md`
- `docs/audits/2026-11-15-follow-up.md`
- `docs/evidence/dependency-bootstrap-2026-11-15.json`
- `docs/experiments/2026-10-21-independent-input-and-gaze.md`
- `docs/experiments/2026-11-13-guided-gaze-lab.md`
- `docs/implementation/2026-10-21-native-product-ui.md`
- `docs/plans/2026-10-08-reliability-audit.md`
- `docs/plans/2026-10-10-tracking-and-clicking.md`
- `docs/plans/2026-10-28-touch-free-release.md`
- `docs/plans/2026-10-30-pinch-latency-recovery.md`
- `docs/plans/2026-10-31-frame-admission.md`
- `docs/recovery/2026-10-07-pointer-lineage.md`
- `docs/superpowers/plans/2026-10-07-testing-tools-progress.md`
- `docs/superpowers/plans/2026-10-07-testing-tools.md`
- `docs/superpowers/plans/2026-10-08-ui-experience-progress.md`
- `docs/superpowers/plans/2026-10-08-ui-experience.md`
- `docs/superpowers/plans/2026-10-11-gesture-mapping-picker.md`
- `docs/superpowers/plans/2026-10-11-usability-excellence.md`
- `docs/superpowers/plans/2026-10-12-guided-calibration.md`
- `docs/superpowers/plans/2026-10-20-gesture-first.md`
- `docs/superpowers/plans/2026-10-28-touchless-runtime.md`
- `docs/superpowers/plans/2026-10-29-independent-click-selection.md`
- `docs/superpowers/plans/2026-10-30-pointer-tracking-continuity.md`
- `docs/superpowers/plans/2026-11-02-aergis-devloop.md`
- `docs/superpowers/plans/2026-11-02-live-diagnostics.md`
- `docs/superpowers/plans/2026-11-15-audit-follow-up.md`
- `docs/superpowers/plans/2026-11-15-contact-attribution.md`
- `docs/superpowers/specs/2026-10-07-testing-tools-design.md`
- `docs/superpowers/specs/2026-10-08-ui-experience-design.md`
- `docs/superpowers/specs/2026-10-11-usability-excellence.md`
- `docs/superpowers/specs/2026-11-02-aergis-devloop-design.md`
- `docs/superpowers/specs/2026-11-02-live-diagnostics-design.md`
- `docs/tracking-mirror-validation.md`
- `docs/ui/2026-10-21-refined-magicpath.md`

## Android resources and manifest

- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/values/control_center_design.xml`
- `app/src/main/res/values/control_upgrades.xml`
- `app/src/main/res/values/motion_strings.xml`
- `app/src/main/res/values/practice_experiments.xml`
- `app/src/main/res/values/product_ui.xml`
- `app/src/main/res/values/secondary_design.xml`
- `app/src/main/res/values/semantic_scan.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values/styles.xml`
- `app/src/main/res/values/supplemental_gestures.xml`
- `app/src/main/res/xml/air_accessibility_service.xml`
- `app/src/main/res/xml/testing_file_paths.xml`

## Kotlin tests

- `app/src/test/java/com/airgesture/control/AccessibleNavigationTest.kt`
- `app/src/test/java/com/airgesture/control/AccessibleRangeTest.kt`
- `app/src/test/java/com/airgesture/control/AccessibleScrollTest.kt`
- `app/src/test/java/com/airgesture/control/ActionDispatchGateTest.kt`
- `app/src/test/java/com/airgesture/control/ActionFeedbackOverlayTest.kt`
- `app/src/test/java/com/airgesture/control/ActionFeedbackTest.kt`
- `app/src/test/java/com/airgesture/control/AergisDevLoopTest.kt`
- `app/src/test/java/com/airgesture/control/AirAccessibilityServiceDispatchTest.kt`
- `app/src/test/java/com/airgesture/control/AirAccessibilityServicePointerUpdateTest.kt`
- `app/src/test/java/com/airgesture/control/AirRuntimeTest.kt`
- `app/src/test/java/com/airgesture/control/ArmedMotionBindingTest.kt`
- `app/src/test/java/com/airgesture/control/AuditRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/BoundedGestureDispatcherTest.kt`
- `app/src/test/java/com/airgesture/control/BoundedGesturePolicyTest.kt`
- `app/src/test/java/com/airgesture/control/CalibrationEngineIntegrationTest.kt`
- `app/src/test/java/com/airgesture/control/CalibrationReachRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/CameraClockTest.kt`
- `app/src/test/java/com/airgesture/control/CameraCoordinateTransformTest.kt`
- `app/src/test/java/com/airgesture/control/CameraFrameInputTest.kt`
- `app/src/test/java/com/airgesture/control/CameraLatencyPolicyTest.kt`
- `app/src/test/java/com/airgesture/control/ClassicPointerMotionFilterTest.kt`
- `app/src/test/java/com/airgesture/control/ClassifierGeometryInterruptionTest.kt`
- `app/src/test/java/com/airgesture/control/ClassifierOccurrenceRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/CommandTrackingEligibilityTest.kt`
- `app/src/test/java/com/airgesture/control/ControlHandPreferenceTest.kt`
- `app/src/test/java/com/airgesture/control/DeferredCameraConversionTest.kt`
- `app/src/test/java/com/airgesture/control/DevLoopCapturedReplayTest.kt`
- `app/src/test/java/com/airgesture/control/DevLoopReplayTest.kt`
- `app/src/test/java/com/airgesture/control/DevLoopSnapshotProviderTest.kt`
- `app/src/test/java/com/airgesture/control/DevLoopWorkerTest.kt`
- `app/src/test/java/com/airgesture/control/DiagnosticActionSummaryTest.kt`
- `app/src/test/java/com/airgesture/control/DiagnosticShareRecoveryTest.kt`
- `app/src/test/java/com/airgesture/control/DirectMotionControllerTest.kt`
- `app/src/test/java/com/airgesture/control/DragActionArbitrationTest.kt`
- `app/src/test/java/com/airgesture/control/FingerGunTest.kt`
- `app/src/test/java/com/airgesture/control/FingertipPatchTrackerTest.kt`
- `app/src/test/java/com/airgesture/control/FrameAdmissionPolicyTest.kt`
- `app/src/test/java/com/airgesture/control/FrameBufferPoolTest.kt`
- `app/src/test/java/com/airgesture/control/GazeAimAssistTest.kt`
- `app/src/test/java/com/airgesture/control/GazeAimComparisonTest.kt`
- `app/src/test/java/com/airgesture/control/GazeCalibrationTest.kt`
- `app/src/test/java/com/airgesture/control/GazeCapturePolicyTest.kt`
- `app/src/test/java/com/airgesture/control/GazeLabActivityTest.kt`
- `app/src/test/java/com/airgesture/control/GazeValidationTest.kt`
- `app/src/test/java/com/airgesture/control/GestureCaptureLifecycleTest.kt`
- `app/src/test/java/com/airgesture/control/GestureCaptureServiceRestartTest.kt`
- `app/src/test/java/com/airgesture/control/GestureFirstContractTest.kt`
- `app/src/test/java/com/airgesture/control/GestureInterpreterRecoveryTest.kt`
- `app/src/test/java/com/airgesture/control/GestureInterpreterSafetyTest.kt`
- `app/src/test/java/com/airgesture/control/GestureInterpreterTest.kt`
- `app/src/test/java/com/airgesture/control/GestureInterpreterThumbMiddleTest.kt`
- `app/src/test/java/com/airgesture/control/GestureMappingPersistenceTest.kt`
- `app/src/test/java/com/airgesture/control/GestureTransactionStateMachineTest.kt`
- `app/src/test/java/com/airgesture/control/GestureTuningTest.kt`
- `app/src/test/java/com/airgesture/control/GestureVisibilityTest.kt`
- `app/src/test/java/com/airgesture/control/GuidedCalibrationFlowTest.kt`
- `app/src/test/java/com/airgesture/control/GuidedControlsPresetTest.kt`
- `app/src/test/java/com/airgesture/control/HandInferencePolicyTest.kt`
- `app/src/test/java/com/airgesture/control/HandModelBundleTest.kt`
- `app/src/test/java/com/airgesture/control/HandOwnershipScenarioTest.kt`
- `app/src/test/java/com/airgesture/control/HandOwnershipTrackerTest.kt`
- `app/src/test/java/com/airgesture/control/HeldPointerTouch.kt`
- `app/src/test/java/com/airgesture/control/IndependentInputTest.kt`
- `app/src/test/java/com/airgesture/control/LandmarkGestureRecognizerTest.kt`
- `app/src/test/java/com/airgesture/control/LandmarkOnlyGestureResultTest.kt`
- `app/src/test/java/com/airgesture/control/LatestFrameProcessorTest.kt`
- `app/src/test/java/com/airgesture/control/LiveActionDiagnosticsTest.kt`
- `app/src/test/java/com/airgesture/control/LiveCalibrationStoreTest.kt`
- `app/src/test/java/com/airgesture/control/LiveDevLoopRuntimeTest.kt`
- `app/src/test/java/com/airgesture/control/LiveDiagnosticBufferTest.kt`
- `app/src/test/java/com/airgesture/control/LiveDiagnosticStoreTest.kt`
- `app/src/test/java/com/airgesture/control/LiveDiagnosticsTest.kt`
- `app/src/test/java/com/airgesture/control/LiveGazeSignalTest.kt`
- `app/src/test/java/com/airgesture/control/LiveInteractionTransactionTest.kt`
- `app/src/test/java/com/airgesture/control/OwnedGestureEvidenceSelectorTest.kt`
- `app/src/test/java/com/airgesture/control/PalmRelativeTipFallbackTest.kt`
- `app/src/test/java/com/airgesture/control/PartialHandFallbackIntegrationTest.kt`
- `app/src/test/java/com/airgesture/control/PinchTapDeliveryTest.kt`
- `app/src/test/java/com/airgesture/control/PipelineMetricsTest.kt`
- `app/src/test/java/com/airgesture/control/PlatformActionsTest.kt`
- `app/src/test/java/com/airgesture/control/PointerAuthorityRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/PointerCalibrationTest.kt`
- `app/src/test/java/com/airgesture/control/PointerContinuityTest.kt`
- `app/src/test/java/com/airgesture/control/PointerCoordinateMapperTest.kt`
- `app/src/test/java/com/airgesture/control/PointerCursorAppearanceTest.kt`
- `app/src/test/java/com/airgesture/control/PointerLineageBenchmarkTest.kt`
- `app/src/test/java/com/airgesture/control/PointerMappingComparisonTest.kt`
- `app/src/test/java/com/airgesture/control/PointerPinchControllerTest.kt`
- `app/src/test/java/com/airgesture/control/PointerRecoveryRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/PointerReplayBenchmarkTest.kt`
- `app/src/test/java/com/airgesture/control/PointerReplayEvidenceTest.kt`
- `app/src/test/java/com/airgesture/control/PointerViewportTest.kt`
- `app/src/test/java/com/airgesture/control/PracticeEngineIntegrationTest.kt`
- `app/src/test/java/com/airgesture/control/PracticeExperimentsTest.kt`
- `app/src/test/java/com/airgesture/control/PrecisionDragControllerTest.kt`
- `app/src/test/java/com/airgesture/control/PrecisionMotionNoiseTest.kt`
- `app/src/test/java/com/airgesture/control/PrecisionPointerFilterCadenceTest.kt`
- `app/src/test/java/com/airgesture/control/PrecisionPointerFilterTest.kt`
- `app/src/test/java/com/airgesture/control/PrecisionPointerNoisyAimTest.kt`
- `app/src/test/java/com/airgesture/control/RegisteredGestureTest.kt`
- `app/src/test/java/com/airgesture/control/SafetyPoliciesTest.kt`
- `app/src/test/java/com/airgesture/control/ScanConfirmationTrackerTest.kt`
- `app/src/test/java/com/airgesture/control/ScreenSelectionStateTest.kt`
- `app/src/test/java/com/airgesture/control/ScreenTargetNavigatorTest.kt`
- `app/src/test/java/com/airgesture/control/SessionStartPolicyTest.kt`
- `app/src/test/java/com/airgesture/control/StaticPoseConfirmationTest.kt`
- `app/src/test/java/com/airgesture/control/SupplementalGestureDetectorTest.kt`
- `app/src/test/java/com/airgesture/control/TargetHighlightOverlayTest.kt`
- `app/src/test/java/com/airgesture/control/TestPdfDocumentShadow.kt`
- `app/src/test/java/com/airgesture/control/TestingToolsRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/TouchFreeCalibrationTest.kt`
- `app/src/test/java/com/airgesture/control/TouchFreeNavigationPresetTest.kt`
- `app/src/test/java/com/airgesture/control/TrackingFrameRateTest.kt`
- `app/src/test/java/com/airgesture/control/TrackingMirrorViewTest.kt`
- `app/src/test/java/com/airgesture/control/Vc49PointerMotionFilterTest.kt`
- `app/src/test/java/com/airgesture/control/VisionResultFreshnessPolicyTest.kt`
- `app/src/test/java/com/airgesture/control/VisionRetryPolicyTest.kt`
- `app/src/test/java/com/airgesture/control/Yuv420PixelsTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/AdaptiveKalmanFilterTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/AspectCorrectPinchTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/ForeshortenedPinchRegressionTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/LowPassFilterTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/OneEuroFilterTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/PartialPinchEvidenceTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/PoseGeometryEvidenceTest.kt`
- `app/src/test/java/com/airgesture/control/filtering/ProjectedPinchContactTest.kt`
- `app/src/test/java/com/airgesture/control/pointer/BoundedPinchContractTest.kt`
- `app/src/test/java/com/airgesture/control/pointer/GesturePipelineTest.kt`
- `app/src/test/java/com/airgesture/control/pointer/PinchConfirmationReplayTest.kt`
- `app/src/test/java/com/airgesture/control/pointer/ThumbMiddleClickTest.kt`
- `app/src/test/java/com/airgesture/control/ui/AergisDestinationTest.kt`
- `app/src/test/java/com/airgesture/control/ui/GestureLabelsTest.kt`
- `app/src/test/java/com/airgesture/control/ui/HomeUiStateTest.kt`
- `app/src/test/java/com/airgesture/control/ui/MotionDirectionBindingsUiTest.kt`
- `app/src/test/java/com/airgesture/control/ui/NativeProductUiTest.kt`
- `app/src/test/java/com/airgesture/control/ui/ProductNavigationTest.kt`
- `app/src/test/java/com/airgesture/control/ui/ProductSessionTest.kt`
- `app/src/test/java/com/airgesture/control/ui/RefinedProductUiTest.kt`

## Host tooling, fixtures and tests

- `tools/aergis_live_collector.py`
- `tools/aergis_live_collector.sh`
- `tools/analyze_pointer_recording.py`
- `tools/fixtures/devloop/a54-1381-stale-manifest.json`
- `tools/fixtures/devloop/a54-1392-quality-gap.json`
- `tools/install_devloop_toolbox.py`
- `tools/production_release.py`
- `tools/smoke_production_signing.py`
- `tools/test_aergis_live_collector.py`
- `tools/test_analyze_pointer_recording.py`
- `tools/test_devloop_toolbox_install.py`
- `tools/test_preview_signing.py`
- `tools/test_production_release.py`
- `tools/test_verify_apk.py`
- `tools/test_verify_dependency_bootstrap.py`
- `tools/test_verify_devloop_pipeline.py`
- `tools/verify_apk.py`
- `tools/verify_dependency_bootstrap.py`
- `tools/verify_devloop_pipeline.py`
