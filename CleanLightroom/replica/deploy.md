# Deploy & Preflight Gate (`StudioRAW` / `/replica-deploy`)

## Verified Preflight Results (2026-12-20)
- **Android Unit Tests (`testDebugUnitTest`)**: `259` total, `0` failed, `0` errors, `0` skipped (`56` XML suites)
- **Android Debug APK (`assembleDebug`)**: `C:\tmp\cleanlr_build\app\outputs\apk\debug\app-debug.apk` (`64.17 MB`), installed & verified live on `emulator-5554`
- **Backend API & Model Server (`pytest`)**: `6 passed` (`CleanLightroom/server/tests/test_cloud_app.py`) + live HTTP smoke test on `http://127.0.0.1:8000` (`7` ONNX models served at `/v1/models/manifest`, landing page `200`, sync/gallery round-trip passed)
- **Feature Parity (`parity.py`)**: `100.0 / 100` (`39` counted features, `23 / 23` must-haves done)
- **WCAG Contrast (`contrast.py`)**: `15` pairs, `0` failing AA (`#0E7C7B` primary teal, `#1DB5A6` luminous teal)
- **Store Listing Lint (`listing.py`)**: `0` errors, `0` warnings
- **Brand Color Sweep (`sweep.py app/src/main`)**: `0` cobalt (`#1473E6`/`#2680EB`) hits remaining; `3` `adobe.com` hits are strictly the standard XMP `xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"` interoperability namespace URI; `547` internal identifier/filename/comment/profile-name references remain queued if renaming internal package/classes before public store release.
- **Visual QA Fixes (`bugs.md`)**: `BUG-001` (`BackHandler` for Drawer/Search/Multi-Select) and `BUG-002` (compact `Remove` pill row fitting cleanly on 1080px) both fixed and verified live on `emulator-5554`.

## Remaining Manual Pre-Publish Steps (User-Owned)
1. Run final physical-device checks for USB-C OTG PTP camera hardware (`PtpImportScreen`), 4K Media3 video/Reels export, and 3-bracket HDR / Panorama camera capture.
2. Replace `http://10.0.2.2:8000/v1/models` dev default in `ModelRegistry.kt` with your production HTTPS release CDN (GitHub Releases / Hugging Face / R2).
3. Populate live `.env.local` credentials from `CleanLightroom/server/.env.example` (`CLEANLR_JWT_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `CLEANLR_S3_*`, `GOOGLE_OAUTH_CLIENT_ID`).
4. Sign a release bundle (`bundleRelease`) and run trademark/domain checks before submitting to Google Play Console.
