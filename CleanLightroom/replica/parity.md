# StudioRAW (CleanLightroom) vs Adobe Lightroom v11.8.15 — `/replica-diff` Report

**Generated:** 2026-12-23  
**Build & Unit Tests:** `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` — **BUILD SUCCESSFUL** (`56` suites, `260` tests, `0` failures, `0` errors, `0` skipped)  
**Target Emulator:** `emulator-5554` (`1080×2424`)

---

## 1. Overall Score & Verdict

- **Feature Parity (`parity.py`):** **`100.0 / 100`** (`39` counted features, **`23 / 23` must-haves done**)
- **Launch-Readiness Gate (not counted in original parity):** `Original Rebrand & Clean-Room Sweep + Contrast + Store Listing Gates` — `partial` (rebrand to `StudioRAW` / teal `#0E7C7B` applied in UI & `MediaStoreWriter`; legacy package/file cleanup still recommended before store submission).
- **Verdict:** **Shippable** for feature parity (`100.0 / 100`, all `23/23` must-haves implemented, `260/260` unit tests passing), with 1 performance optimization (`LaMa FP16` 3-variation single-pass reuse) and 1 screenshot-matching pass recommended before final launch.

### Feature Score by Area
- `Editor_and_Export`: 100.0 (4 features)
- `Light`: 100.0 (1 feature)
- `Tone_Curve`: 100.0 (1 feature)
- `Color`: 100.0 (1 feature)
- `Color_Mix`: 100.0 (1 feature)
- `Color_Grading`: 100.0 (1 feature)
- `Effects`: 100.0 (1 feature)
- `Detail`: 100.0 (2 features)
- `Optics`: 100.0 (1 feature)
- `Crop`: 100.0 (3 features)
- `Masking`: 100.0 (3 features)
- `Lens_Blur`: 100.0 (1 feature)
- `Remove`: 100.0 (2 features)
- `Presets`: 100.0 (1 feature)
- `Profiles`: 100.0 (1 feature)
- `Actions`: 100.0 (1 feature)
- `Camera`: 100.0 (2 features)
- `Video_and_Reels`: 100.0 (3 features)
- `Import`: 100.0 (1 feature)
- `Gallery`: 100.0 (3 features)
- `Community`: 100.0 (2 features)
- `Settings_and_Account`: 100.0 (2 features)
- `Cloud_and_Auth`: 100.0 (1 feature)

**Missing, in build order:** Nothing. Every counted feature is done.

---

## 2. Layout Diff (`imgdiff.py`, edge-map ignoring colour)

> Note: Reference screenshots are `1220×2712` with original sample photos; live captures are `1080×2424` with synthetic test photos (`test_landscape_sunset.jpg` / `test_portrait_subject.jpg`). Different photo edge density strongly depresses raw `imgdiff.py` edge-map scores even when chrome/hierarchy match.

| Screen | Reference vs Live Capture | Layout Score | Primary Diff Note |
| :--- | :--- | :---: | :--- |
| **Tone Curve** | `083439` vs `05_curve.png` | **30.0** (`DIFFERENT`) | Canvas photo content & `1080×2424` vs `1220×2712` viewport |
| **Editor Loupe Light** | `083341` vs `04b_editor_loupe.png` | **27.7** (`DIFFERENT`) | Canvas photo & bottom navigation bar height |
| **Editor Overflow** | `083218` vs `06_overflow.png` | **24.7** (`DIFFERENT`) | Overflow popup includes added `AI Models & Storage` row (9 items vs 8) |
| **Community** | `201235` vs `02_community.png` | **21.5** (`DIFFERENT`) | Different card imagery & feed section vertical offsets |
| **Gallery View Options** | `083818` vs `03_gallery_view_options.png` | **19.5** (`DIFFERENT`) | Grid thumbnail content & sheet anchoring |
| **Color Grading** | `083519` vs `08b_color_grading_fixed.png` | **15.5** (`DIFFERENT`) | Wheel card spacing & canvas photo |
| **Masking** | `201028` vs `09b_mask_active.png` | **10.5** (`DIFFERENT`) | Orientation mismatch (`201028` landscape vs `09b` portrait, `399% taller`) |

---

## 3. Live Emulator Verification (`emulator-5554`)

| Flow | Result | Evidence |
| :--- | :---: | :--- |
| **1:1 Crop Ratio Export** (`2400×1600` -> `Square (1×1)` -> `Save copy to device`) | **PASS** | `ExportImageWorker` returned `SUCCESS`; saved `/sdcard/Pictures/StudioRAW/StudioRAW_20261223_160252.jpg` verified via PIL at **`(1600, 1600)`** (`77804` bytes) with Exposure `+5.00` applied. |
| **Share Sheet Thumbnail Carousel** | **PASS** | `v3_share_carousel.png`: shows `Share 1 Photo`, `Select All`, horizontal multi-photo thumbnail carousel with teal `[✓]` checkboxes, `Share`, `Export as...`, `Content Credentials (C2PA)`, `Save copy to device`. |
| **Remove Processing Banner (No Pill Overlap)** | **PASS** | Fixed in `EditorScreen.kt`: `People / Wires / Reflections / Dust` pills now hide while `isGenAiProcessing` is `true`. Verified in `v4_remove_processing_clean.png`. |
| **On-Device LaMa FP16 Inference** | **PASS (slow on CPU)** | Logcat confirms `Opened local ONNX [lama_fp16] from lama_fp16.onnx via XnnpackExecutionProvider` with zero `EACCES`. First pass cleanly removed the painted stroke. **Perf finding:** `runOfflineLamaRemove` reloads the 101 MB model from disk 3 separate times for `v0`, `v1`, `v2`, causing ~50s+ per variation on emulator CPU. |
| **Contextual Tool Help Guide (`⋮ > Help`)** | **PASS** | Fixed `EditorScreen.kt` to pass active tool dynamically. Opening `Help` from inside `Remove` opened `ContextualToolHelpSheet` directly on **`Generative AI Remove`** (`v5_contextual_help.png`). |

---

## 4. Behaviour Differences & Next Fixes (Priority Order)

1. **Single-Session LaMa 3-Variation Reuse (`AiVisionPipeline.kt` / `EditorViewModel.kt`):**
   - *Original:* Fast cloud Firefly Clio Erase returns 3 options together.
   - *Clone:* Re-opens `lama_fp16.onnx` (101 MB) 3 separate times (`v0`, `v1`, `v2`) on CPU.
   - *Fix:* Run `runLama512Session` **once** inside `SequentialOnnxRunner.runSequential(ID_LAMA)` and synthesize `v1`/`v2` patch variants from the same result (or keep session cached across the 3 variations) to make 3-variation generation ~3× faster.
2. **Pre-rebrand Sweep (`features.csv` Launch Readiness gate):**
   - Run `sweep.py` to clear legacy pre-rebrand identifiers (`CleanLightroom` comments/strings where `StudioRAW` is expected) before store submission.
3. **Editor Overflow Menu Count:**
   - Original `083218` has 8 items; current `StudioRAW` overflow has 9 items (added `AI Models & Storage`). Keep (functional requirement for on-demand models) or move into `Settings`.
4. **Same-Orientation & Same-Photo `imgdiff.py` Pass:**
   - Re-run `Masking` against a portrait reference screenshot (instead of landscape `201028`) for an apples-to-apples layout score.
5. **Real-Device GPU/NNAPI Check:**
   - Emulator runs `XnnpackExecutionProvider` (CPU); test on a physical Android device to confirm `QNN_NPU` / `NNAPI` / `GPU` delegate speedup for `lama_fp16` and `depth_anything_v2_small_fp16`.
