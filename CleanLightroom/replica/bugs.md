# Bug Reports & Fix Loop (`/replica-test`)

## Fixed During Live Visual QA (`emulator-5554`, `2026-12-20`)

### BUG-001 (S3 — Navigation UX)
- **Steps**: Open StudioRAW Library -> tap Navigation Drawer (`hamburger`) -> press system Back button.
- **Expected**: Drawer closes and user stays inside Library.
- **Actual**: App exited directly to Android Home screen (`sr_editor.png`).
- **Fix**: Added `BackHandler(enabled = drawerState.isOpen || searchOpen || isMultiSelectMode)` in `LightroomLibraryScreen.kt` to close the drawer, exit multi-select, or collapse search cleanly.

### BUG-002 (S4 — Cosmetic / Right-edge pill clipping)
- **Steps**: Open photo in Editor -> tap `Remove` -> inspect floating distraction pill row (`sr_remove.png`).
- **Expected**: All four pills (`People`, `Wires`, `Reflections`, `Dust`) fit comfortably with breathing room on 1080px portrait screens.
- **Actual**: `"Sensor Dust"` touched the right viewport edge.
- **Fix**: Shortened labels (`Extra people` -> `People`, `Sensor Dust` -> `Dust`) and tightened pill horizontal padding/spacing (`11.dp`, `6.dp`) in `EditorScreen.kt`. Verified in `sr_pills_v2.png`.

### BUG-003 (S4 — Cosmetic / Undersized Optics icon)
- **Steps**: Open photo in Editor -> tap `Optics` -> compare `"Remove Chromatic Aberration"` and `"Enable Lens Corrections"` icons (`qa_optics.png`).
- **Expected**: Both lens icons match optically at `18.dp`.
- **Actual**: `ic_lr_lens_profile_correction.xml` drew a small path (`16.6..31.4`) inside a `48x48` viewport (`width="48dp"`), making it ~1/3 the height of `ic_lr_chromatic_aberration.xml` (`5..42.8`).
- **Fix**: Wrapped the path in `<group android:pivotX="24.0" android:pivotY="24.0" android:scaleX="2.55" android:scaleY="2.55">` and aligned intrinsic size to `24dp x 24dp` in `ic_lr_lens_profile_correction.xml`. Rebuilt, reinstalled, and visually verified in `qa_optics_fixed.png`.

### BUG-004 (S3 — Layout wrap & contrast in Model Manager Sheet)
- **Steps**: Open photo in Editor -> Overflow -> `AI Models & Storage` -> inspect Desktop LAN Bridge card (`qa_models.png`).
- **Expected**: `"Scan Wi-Fi"` renders as a single-line pill with AA contrast alongside ellipsized title/subtitle; `"Server Config"` uses teal brand token.
- **Actual**: `"Scan Wi-Fi"` wrapped vertically across two lines (`Scan` / `Wi-Fi`), white text sat on `#1DB5A6`, and `"Server Config"` / `"Connect"` used leftover `#38A9FF`.
- **Fix**: Added `Modifier.weight(1f).padding(end = 10.dp)` + `maxLines = 1, softWrap = false` to `"Scan Wi-Fi"`, switched `"Save URL"` and `"Scan Wi-Fi"` backgrounds to `#0E7C7B` (`5.01:1` AA with white text), and replaced `#38A9FF` with `SpectrumBlue` (`#1DB5A6`). Verified in `qa_models_fixed.png`.

### BUG-005 (S4 — Legacy blue accent in Preferences dropdown)
- **Steps**: Open Navigation Drawer -> `Preferences` -> inspect `Import Preset` (`None` pill).
- **Expected**: Luminous `StudioRAW` teal `#1DB5A6`.
- **Actual**: Legacy `#3897F0` blue on pill text and active dropdown row (`qa_preferences.png`).
- **Fix**: Replaced `0xFF3897F0` with `0xFF1DB5A6` in `LibraryDialogsAndWorkspace.kt` (along with `47` other stray `0xFF38A9FF` hits across `ui/`). Verified in `qa_preferences_fixed.png`.

### BUG-006 (S4 — Legacy cyan avatar dot in Community header)
- **Steps**: Switch to `Community` tab -> inspect top-right avatar dot (`qa_community.png`).
- **Expected**: Luminous `StudioRAW` teal `#1DB5A6`.
- **Actual**: Legacy `#16C0FF` cyan circle (`LightroomLibraryScreen.kt:696`).
- **Fix**: Updated avatar circle background to `Color(0xFF1DB5A6)`. Verified in `qa_community_fixed.png`.

### Security & Sync Serialization Fix (`CloudSyncClient.kt`)
- Replaced raw string interpolation in `login()`, `register()`, and `pushPendingOutbox()` with `kotlinx.serialization.json.buildJsonObject` so special characters in email/password/displayName are safely escaped.
- Removed the double-wrapped `{"raw": ...}` envelope on `recipe` outbox ops so FastAPI `/v1/sync/pull` receives unwrapped recipe JSON objects.
- Added 1-tap `AI Models & Storage` overflow menu entries in `EditorScreen.kt` and `EditorScreenLandscape.kt` (previously `ModelManagerBottomSheet` was only reachable from an error banner).

## Live Visual QA Pass Completed (`emulator-5554`, `2026-12-20`)
- Verified screens: `qa_color.png`, `qa_blur.png`, `qa_effects.png`, `qa_detail.png`, `qa_optics_fixed.png`, `qa_profiles.png`, `qa_presets.png`, `qa_export.png`, `qa_account_signedin.png`, `qa_lib_more_scrolled.png`, `qa_reels.png`, `qa_ptp.png`, `qa_community_fixed.png`, `qa_preferences_fixed.png`, `qa_models_fixed.png`.
- Verified live emulator-to-FastAPI (`http://10.0.2.2:8000`) flow: `Create Account` -> `Sync Now` flushed `14` pending delta ops (`Pending Sync Ops: 0`), confirmed `next_rev: 8`, `recipes: 4` via `GET /v1/sync/pull?since=0`, deleted test account via `DELETE /v1/auth/account` (`204`), verified login returned `401`.
- Replaced `591` user-visible `"Authentic Lightroom Mobile preset mined from APK"` description strings (`60` in `MinedPresetLibrary.kt`, `531` in `resources/mined_presets.json`) with `"Curated StudioRAW preset"`.

## Open Items to Verify on Physical Device
- Hardware USB-C OTG PTP camera attach & RAW import (`PtpImportScreen`).
- 4K H.264/HEVC Media3 video grading & 9:16 Reels hardware export (`VideoEditorScreen`, `ReelsComposerScreen`).
- 3-frame EV-bracket HDR merge & 4-shot Panorama camera sweep (`CameraScreen`).
