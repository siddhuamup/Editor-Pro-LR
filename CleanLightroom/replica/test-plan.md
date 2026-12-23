# Test Plan: StudioRAW Mobile & Cloud (`/replica-test`)

Generated from flows `F01`–`F09` in `replica/recon.md`.

| ID | Flow | Scenario | Verification Path | Status |
| --- | --- | --- | --- | --- |
| F01-H1 | Core Photo Loop | Import/Open photo -> Light/Color -> Mask -> Export JPEG | `CleanLightroom` unit + APK smoke | Automated (`testDebugUnitTest`) |
| F01-N1 | Empty Guard | Launch editor without sample/selected image | `EditorViewModel` guard tests | Automated |
| F02-H1 | AI Masking | Subject/Sky/Portrait parsing + Intersect + Overlay Opacity | `MaskingEngine` & `AiExtendedPipelines` | Automated + Manual |
| F03-H1 | Distraction Removal | Extra people / Wires / Reflections / Sensor Dust | `EditorViewModel.executeDistractionOrSmartAction` | Manual UI click-through |
| F04-H1 | Semantic Search | Natural-language query via SQLite FTS4 + CLIP vectors | `CleanRoomParityModulesTest` + Library search | Automated + Manual |
| F05-H1 | HDR / Pano Capture | 3-bracket HDR EV merge + 4-shot Panorama stitch | `CameraScreen` + `MultiFrameCaptureEngine` | Manual camera test |
| F06-H1 | Video Grading | Open MP4 -> Adjust sliders -> Trim -> Frame Grab -> Export | `VideoEditorScreen` + `VideoRecipeEffect` | Manual device test |
| F07-H1 | Reels 9:16 | Select clips -> Pick procedural audio + Preset -> Export | `CleanRoomParityModulesTest` (WAV) + `ReelsComposerScreen` | Automated + UI verified (`qa_reels.png`; HW export pending) |
| F08-H1 | USB PTP Import | Attach PTP camera / open PTP browser -> Selective import | `PtpImportScreen` + `PtpImportManager` | UI empty state verified (`qa_ptp.png`; OTG HW pending) |
| F09-H1 | Cloud Sync & Isolation | Two users push/pull; second user gets empty; conflict forks V.Copy; account delete revokes | `server/tests/test_cloud_app.py` + live emulator-to-FastAPI (`10.0.2.2:8000`) | **6/6 pytest passed (`6.74s`) + live unwrapped recipe sync verified (`HAS_RAW_WRAPPER: False`, `exposure: 0.2`, `next_rev: 2`, `DELETE 204`)** |
| F09-N1 | Billing Webhook Security | Reject forged Stripe signature; deduplicate replayed event | `test_stripe_webhook_signature_and_idempotency` | **pytest passed** |
