# Full Project Audit

Date: 2026-12-31

## Scope and confidence

This is a read-only static review of the current workspace. It covers the CleanLightroom Android source and manifest/build setup, the FastAPI/SQLite backend, image/export/storage paths, root utility scripts, web preview, and test harness sources. At the final status check, the working tree contained ten modified Kotlin files, four modified design/recon documents, and the newly untracked `ProfileDrawerScreens.kt`. Those changes were left untouched.

I did not run a Gradle build, unit tests, pytest, emulator flows, or physical-device checks. Findings labelled “static-confirmed” follow directly from source; behavior and timing risks are labelled separately. This report records the issues found in this pass and cannot guarantee that every latent runtime defect has been found.

## Findings

### P1 — Current uncommitted Android source has a compile-time property error

**Static-confirmed.** `HeadlessGlRenderer.kt` reads `recipe.blur.blurAmount`, but `BlurAdjustments` defines `amount` and has no `blurAmount` property. The app compile should fail at this reference. This is in the pre-existing working-tree change.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/export/HeadlessGlRenderer.kt:176`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/model/EditRecipe.kt:214-223`.

**Fix direction:** use the actual `BlurAdjustments.amount` property, then compile before treating this change as ready.

### P1 — Tiled high-resolution lens-blur export rebuilds AI maps independently per tile

**High-confidence correctness and performance risk in the current uncommitted change.** `TileProcessor` calls `renderBitmap()` once for every 2048-pixel tile. The new lens-blur code builds a fresh OpticalBlurPack inside `renderBitmap()`, so a large image runs subject/depth/clean-plate inference separately for each tile. Each tile can get a different subject matte and focal depth, producing visible blur seams and much longer exports. The four pack bitmaps are uploaded to GL textures but are not recycled in the headless path, adding native bitmap memory pressure across tile iterations.

Evidence: `HeadlessGlRenderer.kt:176-179`; `TileProcessor.kt:158,228`; `StageOpticalLensBlur.kt:109-125,248-261`.

**Fix direction:** prepare one full-image blur pack per export and crop/resample its maps for each tile; recycle the temporary pack bitmaps after the GL upload completes.

### P1 — Generative undo operations are not ordered with photo changes

**High-confidence concurrency risk in the current uncommitted change.** Snapshot pushes are now queued asynchronously on `bitmapUndoDispatcher`, while photo changes call `bitmapUndoStack.clear()` directly on the caller thread. A queued push can therefore land after a photo switch clears the stack. Undo can then restore a bitmap from the previous photo into the newly selected photo. A user can also request undo while a push is queued: the synchronous `isEmpty()` check can return true and drop the action.

The stack count is not exposed as observable state either. The UI reads `canUndoGenerativeEdit()` during recomposition, but completing an asynchronous push does not itself publish a state change, so the restore control can stay stale until something else causes recomposition.

Evidence: `EditorViewModel.kt:522`, `:2522-2545`, `:2597`; `BitmapUndoDiskStack.kt:31-47`.

**Fix direction:** serialize clear, push, and pop on one dispatcher; attach a photo generation/key to queued work; expose the undo count through `StateFlow`.

### P1 — Presigned uploads can bypass the storage quota

**Static-confirmed.** `/v1/media/presign-upload` checks the DB total, then updates an existing asset row without checking whether that row existed or whether the update affected one row. It still returns a signed upload URL when no owned asset exists. The storage PUT route writes the signed object to disk, up to 500 MB per request. Repeating this with unique asset IDs creates files that are absent from the quota query, allowing an authenticated user to exceed the configured quota.

Evidence: `CleanLightroom/server/cloud_app.py:535-557`, `:579-604`.

**Fix direction:** require an existing asset owned by the caller before signing; bind the signed request to the reserved DB row and enforce quota against committed and in-flight uploads.

### P1 — Backend accepts a known fallback JWT signing key

**Deployment-dependent security issue.** If `CLEANLR_JWT_SECRET` is missing, JWT issue and verification use the same hard-coded development value. The storage-token signer has the same fallback. If a production environment misses the variable, an attacker who knows a valid user ID can forge a token accepted by authenticated routes.

Evidence: `CleanLightroom/server/auth.py:40-41`; `CleanLightroom/server/cloud_app.py:503-515`. The `.env.example` asks operators to replace the secret, but startup does not enforce it.

**Fix direction:** fail closed at startup when the key is absent or weak; use separate keys for JWTs and storage signatures; do not keep a production fallback.

### P1 — Billing routes and the premium UI do not verify or complete purchases

**Static-confirmed release gap if paid plans are in scope.** Without a Stripe key, checkout returns a fabricated `test-session` URL. With a key, it returns only `mode=configured` and a plan tier; it does not create a Stripe Checkout Session. The portal route always returns a fabricated test URL. The new premium screen also starts with `proActivated = true`; its plan button only saves `selected_plan_tier` and shows “active”, while the offline restore button only writes an unused boolean. No purchase is verified before the UI claims all tools are unlocked.

Evidence: `CleanLightroom/server/cloud_app.py:745-756`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/ProfileDrawerScreens.kt:952,1310-1313,1425-1428`.

**Fix direction:** implement real server-side Checkout and Customer Portal session creation, or disable the endpoints and related UI until they exist. Verify webhook updates against the session's server-side customer/plan data.

### P1 — Cache-budget enforcement can delete saved generative edits

**Static-confirmed data-loss risk.** `enforceCacheLimitBytes()` treats `filesDir/retouched` as disposable cache and deletes its oldest files when the configured budget is exceeded. The editor loads that file as the selected photo bitmap in preference to the original source. If pruning removes it, the next open silently falls back to the original, losing the persisted result of destructive generative edits such as denoise or remove. The UI describes this limit as temporary renders/previews, which does not make the saved retouch disposable.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/storage/LocalDocumentStore.kt:561-584`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/editor/EditorViewModel.kt:643-650,2543-2550`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/ProfileDrawerScreens.kt:3084-3090`.

**Fix direction:** keep durable edited outputs outside disposable cache pruning, or make them reproducible from durable edit state before deletion. Apply the budget only to files that can safely be regenerated.

### P2 — Previous-settings persistence writes synchronously on every recipe update

**High-confidence performance risk.** `updateRecipe()` calls `saveLastEditedRecipe()` for each recipe update. That function serializes the full recipe and writes a file synchronously. Slider changes call `updateRecipe()` repeatedly, so file I/O and JSON work can run on the UI thread during interaction. This can cause editor jank, especially with large masks and curve state.

The load function also has a no-op key condition: `if (key == currentKey) parsed else parsed`. The caller's key never affects the result, so the code cannot distinguish the active photo from the previous one. That makes the “apply from previous” behavior unreliable after current-photo edits.

Evidence: `EditorViewModel.kt:858-901`; `LocalDocumentStore.kt:446-471`.

**Fix direction:** save only the committed last-edited snapshot through the existing background/debounced persistence path, and define/test the intended key rule for “previous” settings.

### P2 — Thumbnail decode paths can leak content streams on failure

**Static-confirmed resource-management defect.** `loadOrGenerateThumbnail()` closes each `InputStream` only after decode returns normally. If `decodeStream()` throws, the catch returns null without closing the stream. Repeated failures on unreadable or damaged gallery items can retain file descriptors longer than intended.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/catalog/ThumbnailCache.kt:82-112`.

**Fix direction:** use `contentResolver.openInputStream(uri)?.use { ... }` for both bounds and bitmap decoding.

### P2 — Cache limit defaults disagree and the UI can understate actual cleanup

**Static-confirmed configuration/UI mismatch.** On a fresh install, the library startup enforcement defaults to 4 GB, while Local Storage displays 10 GB for the same missing preference. Users can therefore see 10 GB while the app applies 4 GB at launch. The configured limit is enforced at launch and when changed, rather than continuously as new cache files are written.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/LightroomLibraryScreen.kt:160-165`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/ProfileDrawerScreens.kt:2839,3084-3090`.

**Fix direction:** use one shared default and enforce it consistently; show which data classes may be evicted before the user selects a limit.

### P2 — Several preference controls save values that no feature reads

**Static-confirmed behavior gap in the current source tree.** The new settings screens save `auto_import_photos`, `auto_add_videos`, `people_view_enabled`, `hdr_edit_default_new_photos`, `raw_default_mode`, `c2pa_include_producer`, `c2pa_include_edits`, `c2pa_store_mode`, and `send_usage_info`, but no feature path reads those values to perform the advertised behavior. The controls therefore appear functional and persist across launches while their behavior is not applied. `haptics_enabled` and `prefer_p3_preview` are also written/read by settings UI without a product-path consumer. `c2pa_default_enabled` is connected to the default checkbox in export/share sheets, but the other C2PA detail toggles are not.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/ProfileDrawerScreens.kt:1886-1938,1958-1972,1991-2041,2096-2168,2181-2269`; `ExportConfigBottomSheet.kt:96-104` and `EditorWorkspaceBars.kt:915-924` read only the C2PA default checkbox value.

**Fix direction:** connect each setting to the relevant import, people, RAW, C2PA, display, or interaction path, or label it as unavailable until that path exists.

### P2 — Landscape profile previews can leak bitmaps when recomposition cancels rendering

**High-confidence memory risk in the current uncommitted UI change.** The landscape profile panel eagerly renders a new bitmap for every profile in the active group, or every profile in the app while Browse is open. If the `LaunchedEffect` is cancelled while the background render block is running (for example, after changing groups or photos), the local rendered map is never published and there is no `finally` cleanup for those newly allocated bitmaps. Repeated changes can leave many thumbnails for garbage collection without their native bitmap memory being released.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/editor/LandscapeAdjustmentPanels.kt:1229-1255`; `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/editor/LightroomPanelsRefined.kt:1087-1094`.

**Fix direction:** render only visible profile cards or recycle every generated bitmap when the effect is cancelled before publishing its result.

### P2 — Cleartext HTTP is enabled for every host

**Static-confirmed configuration weakness.** The app-wide network policy allows cleartext traffic to arbitrary hosts, not only the local LAN bridge. If a production API or model base URL is set to HTTP, requests and responses can be intercepted or modified on the network.

Evidence: `CleanLightroom/app/src/main/res/xml/network_security_config.xml:2-7`.

**Fix direction:** keep release traffic HTTPS-only and scope any LAN HTTP exception to debug builds or a narrow domain configuration.

### P2 — AI model defaults point to the Android emulator host

**Static-confirmed release configuration gap.** Model downloads default to `http://10.0.2.2:8000`, which is the Android emulator's host bridge, not a production address available to a normal phone user. A clean physical install without sideloaded or bundled models cannot fetch the default remote models. The deployment notes already identify this as an unfinished publish step.

Evidence: `ModelRegistry.kt:167-186`; `replica/deploy.md:12`.

**Fix direction:** inject a production HTTPS CDN base URL into release builds and make the build reject a development-only default.

### P2 — SQLite schema has no migration path

**Static-confirmed upgrade risk.** `init_db()` creates tables with `CREATE TABLE IF NOT EXISTS` and does not version or migrate an existing database. Existing installations will retain old table shapes when fields are added, which can cause runtime SQL failures after an app update.

Evidence: `CleanLightroom/server/database.py:11-17` and the table creation block through line 128; no `ALTER TABLE` or migration runner is present.

**Fix direction:** add numbered migrations and test upgrading a database created by the previous release.

### P2 — Incoming multi-photo share intents are not handled

**Static-confirmed feature gap if multi-share is intended.** The activity handles `ACTION_VIEW` and one `ACTION_SEND` stream, but has no `ACTION_SEND_MULTIPLE` receiver in the manifest or `MainActivity`. A gallery app's multi-select share action will not import those items into StudioRAW.

Evidence: `AndroidManifest.xml:42-53`; `MainActivity.kt:153-171`.

**Fix direction:** add the multiple-share action and handle `EXTRA_STREAM`/`ClipData` with URI permission checks and a clear multi-import flow.

### P2 — Repository tracks local databases and media fixtures

**Static-confirmed repository hygiene/data risk.** The Git index contains both cloud SQLite databases, local-storage DNG objects, and root media files including a video, HEIC, and DNG. These increase repository history and may carry personal metadata or material that should not be distributed. Their contents were not inspected for personal information.

Evidence: tracked paths include `cleanlr_cloud.db`, `CleanLightroom/server/cleanlr_cloud.db`, `CleanLightroom/server/.local_storage/**/test.dng`, plus root media files. The root `.gitignore` does not exclude these paths.

**Fix direction:** decide which are sanitized test fixtures, move those to a deliberate fixture location, remove local DB/storage artifacts from tracking, and add ignore rules.

### P2 — Asset-mining scripts conflict with the clean-room project description

**Static-confirmed provenance inconsistency.** Root scripts explicitly open a locally supplied Lightroom APK and extract profiles, presets, and vector assets into project source/assets. The app README describes the app as clean-room. This creates a source-provenance and distribution risk until each asset's authorization and license is documented.

Evidence: `mine_apk_svgs.py:18-21`, `mine_apk_profiles.py:8-12`, `mine_apk_presets.py:8-12`; `CleanLightroom/README.md` describes a clean-room application.

**Fix direction:** record provenance and permissions for every shipped asset, or replace unlicensed extracted assets with independently created assets.

### P3 — Test harness is tied to one manually prepared emulator

**Static-confirmed test portability weakness.** The E2E fixture asserts that `emulator-5554` is online and assumes the app can be restarted into an editor state. It does not expose a portable device selection or hermetic fixture setup. The root and nested test launchers also duplicate entry points, which makes it easy to run the wrong suite.

Evidence: `CleanLightroom/tests/e2e/conftest.py:17-20`; root `run_e2e_tests.py`; `tests/e2e/runner.py`.

**Fix direction:** read the device serial from configuration, provision test media/app state explicitly, and keep one documented suite entry point.

### P3 — Core editor files remain too large for safe change isolation

**Maintainability issue.** `EditorScreen.kt` and `EditorViewModel.kt` are each over 4,500 lines; camera, masking, AI, and library screens also contain several thousand lines. This makes state ownership, cancellation, UI lifecycle, and regression review harder. Existing helper/state-holder extractions help, but the core files are still broad change surfaces.

Evidence: `CleanLightroom/app/src/main/kotlin/com/cleanlr/ui/editor/EditorScreen.kt`; `EditorViewModel.kt`; `AiVisionPipeline.kt`; `CameraScreen.kt`; `LightroomLibraryScreen.kt`.

**Fix direction:** split by stable workflows and owners: photo loading, edit history, masks, export, and camera lifecycle. Keep state transitions in focused holders with explicit contracts.

### P3 — Upgrade notes are stale relative to source

**Static-confirmed documentation drift.** `MASTER_UPGRADE_PLAN.md` lists wiring Smart Cull, Auto Mask, LUT export, and high-bit-depth RAW as remaining work. Current source has call sites for these features. The notes can lead future work to repeat already completed wiring.

Evidence: `CleanLightroom/MASTER_UPGRADE_PLAN.md:38-50`; current call sites in `LightroomLibraryScreen.kt:995`, `MaskEvaluator.kt:135`, `EditorViewModel.kt:555,2203-2227`.

**Fix direction:** update the plan to separate completed work, known limitations, and work that still needs runtime verification.

### P3 — Root scripts are machine-specific and not reproducible

**Static-confirmed.** APK mining and some tests hard-code `C:\Users\Siddhu\Downloads\Lightroom.apk` or the current desktop workspace path. They cannot be run by another developer or CI without source edits and can write generated output into tracked production source paths.

Evidence: `mine_apk_svgs.py:20-21`; `mine_apk_profiles.py:8-12`; `mine_apk_presets.py:8-12`; `tests/test_adversarial_svgs.py:27`; `tests/test_adversarial_svg_mining.py:24-26`.

**Fix direction:** use command-line arguments/configuration, write to a temporary output directory by default, and make generated source updates explicit.

## Priority order

1. Fix the unresolved `recipe.blur.blurAmount` reference and compile the current working tree.
2. Move lens-blur AI map preparation out of the per-tile render loop and release temporary bitmaps.
3. Fix upload ownership/quota enforcement and remove the backend's default signing key.
4. Serialize bitmap undo operations and publish undo availability as state.
5. Implement or disable billing; set HTTPS model endpoints and narrow cleartext policy.
6. Protect saved retouches from cache eviction; align cache-limit defaults, then fix stream handling, schema migrations, and previous-settings behavior.
7. Clean tracked local data, document asset provenance, and simplify the test/release instructions.

## Verification still needed

- Gradle compile/unit tests, pytest, and emulator tests were not run during this review.
- The undo race, actual quota exhaustion behavior, real billing interaction, physical-device model downloads, and multi-share flow need runtime checks after fixes.
- No visual parity claim is made from source review alone.
