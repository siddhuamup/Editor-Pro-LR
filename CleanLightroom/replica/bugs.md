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
- **Fix**: Shortened labels (`Extra people` -> `People`, `Sensor Dust` -> `Dust`) and tightened pill horizontal padding/spacing (`11.dp`, `6.dp`) in `EditorScreen.kt`.

## Open Items to Verify on Physical Device
- Hardware USB-C OTG PTP camera attach & RAW import (`PtpImportScreen`).
- 4K H.264/HEVC Media3 video grading & 9:16 Reels hardware export (`VideoEditorScreen`, `ReelsComposerScreen`).
- 3-frame EV-bracket HDR merge & 4-shot Panorama camera sweep (`CameraScreen`).
