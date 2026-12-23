# Deploy & Preflight Gate (`StudioRAW` / `/replica-deploy`)

## Verified Preflight Results (2026-12-20)
- **Android Unit Tests (`testDebugUnitTest`)**: `260` total, `0` failed, `0` errors, `0` skipped (`56` XML suites)
- **Android Debug APK (`assembleDebug`)**: `C:\tmp\cleanlr_build\app\outputs\apk\debug\app-debug.apk` (`65.93 MB`), reinstalled & verified live on `emulator-5554`
- **Backend API & Model Server (`pytest`)**: `6 passed in 3.38s` (`CleanLightroom/server/tests/test_cloud_app.py`) + live emulator-to-FastAPI unwrapped recipe sync verified (`http://10.0.2.2:8000`: register → `Auto` edit → `Sync Now` → `/v1/sync/pull` returned `next_rev: 2`, `recipes: 1`, `HAS_RAW_WRAPPER: False`, `exposure: 0.2`, `DELETE /v1/auth/account` `204`) + **`9` ONNX models cached offline on device (`745 MB`, `9/16 Ready`)** and served at `/v1/models/manifest`, including newly exported `teed_biped_fp32.onnx` (`250.1 KB`) & `ldc_biped_fp32.onnx` (`2.58 MB`) — live `Remove -> Wires` inference verified (`127 ms`, `1/1 session`, `XnnpackExecutionProvider`).
- **Feature Parity (`parity.py`)**: `100.0 / 100` (`39` counted features, `23 / 23` must-haves done)
- **WCAG Contrast (`contrast.py`)**: `15` pairs, `0` failing AA (`#0E7C7B` primary teal, `#1DB5A6` luminous teal)
- **Store Listing Lint (`listing.py`)**: `0` errors, `0` warnings
- **Brand & Copy Sweep (`sweep.py app/src/main`)**: `0` cobalt (`#1473E6`/`#2680EB`) hits; `591` preset descriptions updated to `"Curated StudioRAW preset"`; `36` remaining user-visible notification/dialog/export/MediaStore strings (`Pictures/StudioRAW`, `Movies/StudioRAW`, `DCIM/StudioRAW`, `StudioRAW Export`, `StudioRAW Share`, `Content Credentials (StudioRAW 1.0)`) updated across `14` production files + `2` test files. Remaining internal hits are the `3` standard XMP `xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"` interoperability URIs plus internal filenames/identifiers/profile compatibility names (e.g., `"Adobe Color"` tested by `ProfileManagerTest.kt`).
- **Visual QA Fixes (`bugs.md`)**: `BUG-001` (`BackHandler` for Drawer/Search/Multi-Select), `BUG-002` (compact `Remove` pill row fitting cleanly on 1080px), `BUG-003` (`ic_lr_lens_profile_correction.xml` scaled to match `ic_lr_chromatic_aberration.xml`), `BUG-004` (`ModelManagerSheet` single-line `Scan Wi-Fi` pill + `#0E7C7B` AA button contrast), `BUG-005` (`Preferences` teal dropdown), and `BUG-006` (`Community` teal avatar dot) — plus `50` stray blue hexes replaced with `#1DB5A6`, `CloudSyncClient.kt` safe JSON encoding + unwrapped recipe payloads, and 1-tap `AI Models & Storage` overflow menu entries — all verified live on `emulator-5554`.

## Remaining Manual Pre-Publish Steps (User-Owned)
1. Run final physical-device checks for USB-C OTG PTP camera hardware (`PtpImportScreen`), 4K Media3 video/Reels export, and 3-bracket HDR / Panorama camera capture.
2. Replace `http://10.0.2.2:8000/v1/models` dev default in `ModelRegistry.kt` with your production HTTPS release CDN (GitHub Releases / Hugging Face / R2).
3. Populate live `.env.local` credentials from `CleanLightroom/server/.env.example` (`CLEANLR_JWT_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `CLEANLR_S3_*`, `GOOGLE_OAUTH_CLIENT_ID`).
4. Sign a release bundle (`bundleRelease`) and run trademark/domain checks before submitting to Google Play Console.
