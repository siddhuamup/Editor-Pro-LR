# CleanLightroom (StudioRAW) — Beat-Lightroom Master Upgrade Plan & Verification Guide

## Hard Constraints (Never Violate)
1. **SVG Icons**: NEVER replace or alter any existing SVG icons (`R.drawable.ic_lr_*`, `assets/mined_svg/*`).
2. **Dual Theme**: Preserve both `StudioRAW Teal` (default) and `Lightroom Blue` via `AppThemeState.current` / `SpectrumBlue` / `SpectrumActiveDot`.
3. **350 MB APK Budget**: Offline-first ONNX models, single fixed best model per task, no model-selector UI.
4. **BYOS Privacy**: Opt-in Google Drive sync (`drive.file` + `drive.appdata`), Hybrid AI using user-owned quota / LAN Flux Fill.

---

## Already Implemented (Ready for Gradle Build & Test in Antigravity IDE)

### 1. Backend Security & Stability (`server/`)
- `auth.py`: HS256 JWT enforcement, 300s Stripe webhook replay protection, thread-safe bounded `SlidingWindowRateLimiter`.
- `cloud_app.py`: Lifespan SQLite close, security headers middleware, rate limits on likes/feedback, strict `sync_push` validation, `virtual_copies` in `sync_pull`, `storage_quota_bytes` enforcement, realpath-safe atomic dev storage.
- `flux_fill_server.py`: Fixed Windows temp-file handle leak, Pydantic validation, 2048px OOM guard, 180s subprocess timeout.

### 2. GPU Shaders & Color Science (`app/src/main/assets/shaders/` + `engine/stage/`)
- `stage3_exposure_tone.frag`: Smooth negative highlight recovery in log2 space + SDR filmic highlight chroma roll-off.
- `stage6_color_science.frag`: Shadow noise guard on positive Vibrance + HDR-safe perceptual weight clamp.
- `stage9_color_management.frag`: AgX-inspired smooth highlight chroma roll-off for saturated SDR highlights.
- `engine/stage/CubeLutExporter.kt` (**NEW**): True 33x33x33 Adobe / DaVinci Resolve `.cube` 3D LUT exporter from any `EditRecipe`.

### 3. UI Micro-Detailing, Behaviour & Recomposition (`ui/`)
- `ui/theme/SpectrumUiPolishKit.kt` (**NEW**): Darkroom motion/spacing/haptics tokens, `darkroomTopRim()`, `ModifiedAccentDot`, `SpectrumReadoutPill`.
- `ui/editor/CanvasTouchGestures.kt`: Single-finger pan while zoomed, debounced single-vs-double tap (no UI flash), jump-free pinch reset, density-aware touchSlop, working two-finger long-press.
- `ui/editor/LoupeCanvas.kt`: 15fps histogram throttling, tone-curve LUT caching, pending mask flush on `onSurfaceCreated`, zero-lag `snap()` during active pinch/pan, `rememberUpdatedState` stale-closure fixes, unified Detail-tab & Info-Overlay zoom/pan + zoom-aware inverse coordinate mapping (`mapScreenToImageNorm`).
- `ui/editor/EditorScreen.kt`: `CompositingStrategy.Offscreen` fix on `fadingEdge`, layered `BackHandler`, isolated `EditorLiveHistogramSlot` (stops 15fps histogram recompositions at root).
- `ui/editor/EditorViewModel.kt` + `ui/editor/state/BitmapUndoDiskStack.kt` (**NEW**): Hybrid RAM(2) + Disk LRU(5) generative undo stack, photo-switch & `onCleared()` cleanup, cancellable `transientToastJob`.

### 4. RAW, Masking & Smart Catalog Engines (`raw/`, `mask/`, `catalog/`)
- `raw/RawDecoder.kt` + `raw/RawMetadata.kt`: Orientation-safe embedded preview, API 28+ Display P3 wide-gamut `decodeHighBitDepthRaw`, full EXIF/DNG metadata + OEM camera color matrices (`Sony`, `Canon`, `Nikon`, `Fujifilm`, `Apple/Google/Samsung`).
- `mask/EdgeAwareBrushRefiner.kt` (**NEW**): O(N) separable guided-filter edge-aware mask refinement ("Auto Mask").
- `catalog/SmartCullAnalyzer.kt` (**NEW**): Offline Laplacian sharpness + exposure clipping Auto-Cull engine (`PICK / REVIEW / REJECT_BLURRY / REJECT_EXPOSURE`).

---

## Remaining Antigravity IDE Work (Requires Gradle / NDK / Emulator Loop)
1. **Build & Test Gate**: Run `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest` and fix any minor import/signature issues across all new & modified files.
2. **Wire New Engines into UI**:
   - Add "Export .cube 3D LUT" button in `ExportConfigBottomSheet.kt` calling `CubeLutExporter.exportToCubeFile(...)`.
   - Wire `EdgeAwareBrushRefiner.refineMask(...)` to an "Auto Mask" toggle in Masking Brush panel.
   - Wire `SmartCullAnalyzer.analyze(...)` to a "Smart Auto-Cull" batch action in Library/Catalog toolbar.
   - Wire `RawDecoder.decodeHighBitDepthRaw(...)` for `.dng`/RAW URIs in `EditorViewModel.loadFromUri(...)`.
3. **Architecture Split (Phase 1 Completion)**:
   - Extract `EditorTopBarSlot`, `EditorToolShelfSlot`, and `EditorModalHost` out of `EditorScreen.kt` (290 KB).
   - Extract `MaskingStateHolder` and `CropGeometryStateHolder` out of `EditorViewModel.kt` (220 KB).
4. **Native 16-bit LibRaw NDK + 4K Video + Pro Camera2 RAW (Phases 3–4)**:
   - Add LibRaw C++ NDK module for true 16-bit linear sensor demosaic (`GL_RGBA16F`).
   - Connect the 9-stage GLSL pipeline to `engine/video/` (`MediaCodec` + `SurfaceTexture`) for 4K 60fps LUT/Preset video grading.
   - Add `Macrobenchmark` + `Baseline Profiles` for instant cold-start.
