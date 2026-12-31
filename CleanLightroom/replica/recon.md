# Recon map: Mobile RAW Photo & Video Studio v11.8.15 (Android + Web Companion)

Scope: Complete non-destructive RAW/JPEG photo catalog, 9-stage GPU develop & AI masking studio, pro camera + multi-frame HDR/Panorama capture, Video/Reels color grading & composer, USB OTG PTP DSLR tethering, C2PA provenance, and cloud catalog sync + web sharing.
For: Photographers and creators seeking full offline-first mobile studio speed without forced subscription lock-in.
Date: 2026-12-09

## Sources

| # | source | URL / Path | notes |
| --- | --- | --- | --- |
| 1 | Public design reference screenshots | `CleanLightroom/design-reference/` (`PANEL_MANIFEST.json`) | 102 captured screens across 20 panel folders (portrait & landscape) |
| 2 | APK behavioral & component audit | Offline REA dumps (`dex_analysis.txt`, `assets_and_manifest.txt`, `lr_deep_details.txt`) | Manifest activities, pipeline stages, 67 Sensei model capabilities |
| 3 | Existing clean-room codebase | `CleanLightroom/app/src/main/kotlin/com/cleanlr/` | Compose UI + 9-stage GLSL ES `RenderPipeline` + ONNX Runtime 1.20.0 |
| 4 | Local LAN GenAI server | `CleanLightroom/server/flux_fill_server.py` | FastAPI + Zeroconf mDNS bridge |

## Core loop

Import, capture (or tether via USB PTP) RAW/JPEG/Video media -> browse & semantically search an indexed local/cloud catalog -> edit non-destructively on GPU with AI masks/lens blur/remove/presets -> export with full EXIF/XMP/C2PA or share interactive web galleries and remixes.

## Screens

| ID | screen | route / how to reach | purpose | key components | states seen |
| --- | --- | --- | --- | --- | --- |
| S01 | Device & Cloud Library Grid | App start -> Library tab (`Device`, `All Photos`, `Albums`, `Folders`) | Browse device MediaStore & cloud catalog | Fast-scroll thumbnail grid, multi-select bar, filter chips, sort/view menu | empty, loading, populated, multi-select, offline |
| S02 | Semantic & Metadata Search | Library -> Search bar | Search by natural language, camera, lens, EXIF, flags, people | Query chips, visual similarity, face cluster pills | empty, typing, results, no-match |
| S03 | People & Face Clusters | Library -> People tab | Cluster detected faces & rename people | Avatar tiles, merge/rename dialog | empty, scanning, clustered, error |
| S04 | Recently Deleted (60-day Trash) | Library -> Deleted | Recover or permanently purge soft-deleted items & virtual copies | Retention countdown badges, restore/purge actions | empty, populated |
| S05 | Interactive Learn & Community Remix | Library -> Learn / Community tabs | Interactive edit walkthroughs & remixable preset feed | Category carousel, step-by-step replay preview, Apply/Save Preset | offline-cached, online, empty |
| S06 | Profile Navigation Drawer | Library -> Top-Left Menu | Profile avatar header + 9 menu routes + social strip | Avatar circle, flat icon+label rows, divider, social icons | signed-out-local, signed-in, drive-syncing |
| S06a | Account Sub-Drawer | S06 -> Account / Community Avatar | Profile card, Sign In/Out + Restore pills, Plan card + Upgrade pill CTA, Generative/AI Credits bar, Google Drive BYOS card, Delete/Reset action | Profile block, outlined pills, bordered cards, progress bar | signed-out, signed-in, drive-connected |
| S06b | Premium Features Sub-Drawer | S06 -> Premium Features / S06a Upgrade | Fullscreen Pro plans, Free vs Pro comparison table, hero cards | Hero card, feature carousel, comparison table, CTA pill | free-preview, pro-unlocked |
| S06c | Early Access (Tech Previews) Sub-Drawer | S06 -> Early access | Notify switch, flask disclaimer, experimental ONNX/Camera toggles, Leave Feedback sheet | Warning card, toggle rows, feedback sheet | enabled, disabled, feedback-sent |
| S06d | Preferences & 7 Nested Sub-Drawers | S06 -> Preferences | Grouped black-gapped nav rows (`Enable Auto Add`, `People View`, `Photo Import Options`, `Content Credentials`, `Appearance & Interface`, `Cloud & Google Drive Sync`, `Send Usage Info`), `Use Cellular Data`, `IMAGE QUALITY` toggles, AI Models link | Flush #1D1D1D groups, 8dp #000000 dividers, sub-pages with back nav | main, auto-add, people, import, c2pa, theme, drive, usage |
| S06e | What's New Sub-Drawer | S06 -> What's New | Release changelog showcase cards with deep tool launchers | Release hero, feature cards, try buttons | v1.5.0 |
| S06f | About StudioRAW Sub-Drawer | S06 -> About StudioRAW | App build version row, legal notice links drawer, open-source & engine credits list | Metadata row, blue links, credits list, notice modal | default, notice-open |
| S06g | Local Storage Sub-Drawer | S06 -> Local storage / Top Bar Cloud | Device/App storage dropdown, Space Used bar + expandable Details breakdown, Cache size limit dropdown, Clear Cache pill button | Storage bar, expandable details, outlined dropdown, pill button | empty-cache, populated-cache, details-expanded |
| S06h | Help & Support Sub-Drawer | S06 -> Help & Support | Grouped support cards, `Gesture & Keyboard Shortcuts` sub-drawer, FAQs sub-drawer, Reset Coach Marks, Report an Issue sheet, Diagnostic Mode switch | Black-gapped groups, shortcuts table, bug report modal, diagnostic toggle | default, diagnostic-on, shortcuts-open |
| S06i | Notifications Sub-Drawer | Library Top Bar -> Bell | Sync, import, C2PA, and AI model activity feed with filters | Top bar, filter pills, notification list, empty state | empty, populated |
| S06j | Rate StudioRAW Sheet | S06 -> Rate StudioRAW | Interactive 5-star gold rating sheet & feedback submission | 5-star bar, tag chips, comment field, submit CTA | unrated, rated, submitted |
| S07 | Loupe Photo Editor (Portrait & Landscape) | Tap photo in Library | Primary non-destructive develop canvas & tool dock | GLES preview canvas, interactive histogram, filmstrip, clipping overlays, Before/After, Undo/Redo, Compare | loading, editing, comparing, clean-screen, landscape |
| S08 | Auto / Light / Color / Effects / Detail / Optics | Editor bottom dock | Global tonal, WB, RGB/Luma Tone Curves, HSL/Point Color, Color Grading wheels, Dehaze/Vignette/Grain, Sharpen/Denoise, Lens Profile | Ramped sliders, spline curve canvas, 3-way wheels, color swatch picker | default, modified, auto-computed |
| S09 | Lens Blur Studio | Editor -> Blur | Depth-map bokeh, bokeh shapes, focus range & visualize depth | `Depth Anything V2` map, aperture slider, bokeh selector, brush refine | downloading-model, preview, painting-depth |
| S10 | Masking Panel & Overlay | Editor -> Masking | Layered AI & manual masks (`Subject`, `Sky`, `Background`, `Objects`, `People`, `Brush`, `Linear`, `Radial`, `Color/Luminance/Depth Range`) | Mask layer stack, Intersect/Subtract/Invert/Duplicate/Rename, Overlay Opacity, per-layer Light/Color/Effects/Detail/Optics/Curve | no-masks, mask-selected, painting, intersecting |
| S11 | Healing, Clone & Distraction Remove | Editor -> Remove | Generative/LAMA object removal, Clone/Heal source, Wire/Reflection/Dust removal | Brush size/feather, spot source handle, AI remove vs Clone vs Heal toggle, LAN/On-device progress | idle, brushing, inferring, refining |
| S12 | Geometry, Crop & Auto-Crop / Expand | Editor -> Crop | Aspect ratios, straighten/guided upright, flip/rotate, AI Smart Crop, Gen Expand | Gesture crop box, horizon dial, upright grid, outpaint canvas | default, dragging, expanding |
| S13 | Presets & Profiles Browser | Editor -> Presets / Profiles | Built-in, Adaptive AI, User/Imported XMP `.xmp`/`.dng` presets + Profile Amount | Category accordion, live thumbnail strip, Amount slider (`0..200`), Import XMP | default, adaptive-inferring, imported |
| S14 | Versions, Snapshots & Info/Metadata | Editor -> Versions / Info | Named snapshots, edit history timeline, IPTC/EXIF/GPS/C2PA inspection | Snapshot list, compare view, editable title/caption/copyright | empty, populated |
| S15 | Export & Batch Export Sheet | Editor/Library -> Share / Export | Format (`JPEG`, `AVIF`, `DNG`, `TIFF`, `Original`), resize, sharpening, 7-flag metadata checklist, C2PA signing, Edit Replay MP4 | Config sheet, C2PA toggle, filename templates, WorkManager progress notification | configuring, exporting, completed, error |
| S16 | Pro Camera & Multi-Frame Capture | Library/Editor -> Camera | Auto, Pro (`ISO`, `SS`, `EV`, `WB`, `MF`), DNG RAW, Long Exposure, HDR 3-bracket, Panorama sweep | Focus peaking, zebra clipping, leveler, lens switcher, timer/AEB bar | preview, capturing, hdr-merging, pano-stitching |
| S17 | Video Player & Non-Destructive Grading | Tap video in Library | Play video with live GLSL `EditRecipe` look, trim handles, speed, audio mute, Frame Grab | Media3 `ExoPlayer` + `GL` surface, trim range slider, Frame Grab button | playing, paused, scrubbing, exporting-video |
| S18 | Reels / Beat-Sync Video Composer | Library -> Create Reel / Multi-video | Combine photos/clips, apply LUT/preset looks, transitions, music tracks, 9:16 export | Timeline clip sequencer, transition chips, audio track selector | drafting, previewing, rendering-mp4 |
| S19 | USB OTG / PTP Direct DSLR Import | Plug USB-C camera / Library -> USB Import | Browse tethered camera storage via PTP/MTP, preview RAW/JPEG thumbnails, selective batch import | `UsbManager` permission prompt, grid selector, Auto-Import folder picker | detached, awaiting-permission, scanning-ptp, importing |
| S20 | Web Shared Gallery & Auth Onboarding | Share Link (`share` / `gallery/{slug}`) & Account Sign-in | Email/Google auth, web proofing album, client favorites/comments, Remix gallery | Auth form, responsive grid gallery, favorite heart, JSON recipe downloader | signed-out, authenticated, public-gallery |

## Flows

```
F01 First-run import, edit & export (Photo Core Loop)
    S01 Library -> S07 Loupe -> S08 Light/Color -> S10 Masking -> S15 Export
    happy path clicks: 6
    edge: empty photo guard, huge 50MP DNG OOM fallback, mid-export kill recovery, missing AI model prompt

F02 Multi-layer AI masking with intersection & portrait attributes
    S07 Loupe -> S10 Select Subject/People/Objects -> Intersect/Subtract -> Local Adjustments
    happy path clicks: 4
    edge: multiple faces detected, face without sclera confidence, overlay opacity 0..100, undo stack across masks

F03 Distraction & Object Removal (Spot / Wire / Reflection / GenAI)
    S07 Loupe -> S11 Remove -> Choose mode (AI / Wire / Reflection / Dust / Heal / Clone) -> Apply
    happy path clicks: 4
    edge: on-device LAMA vs LAN FLUX server offline fallback, mask at image border

F04 Semantic & Natural-Language Catalog Search
    S01 Library -> S02 Search ("sunset beach dog") -> Filter rated/RAW -> Open in S07
    happy path clicks: 3
    edge: index still building in background, CLIP model not yet downloaded, zero matches

F05 Pro HDR / Panorama Capture & Develop
    S16 Camera (HDR/Pano mode) -> Capture burst/sweep -> On-device alignment merge -> S07 Loupe
    happy path clicks: 3
    edge: handheld motion blur between EV brackets, camera permission denied, low storage

F06 Video Color Grading & Frame Grab
    S01 Library (pick MP4/MOV) -> S17 Video Editor -> Apply Preset / Light & Color -> Trim -> Extract Still Frame / Export MP4
    happy path clicks: 5
    edge: 4K 60fps decoder surface resize, HDR HLG/PQ tone map, audio sample-rate mismatch on trim

F07 Reels Multi-Clip Creation
    S01 Multi-select photos/videos -> S18 Reels Composer -> Pick music & transition -> Export 9:16 MP4
    happy path clicks: 5
    edge: single photo minimum duration, background Transformer cancellation

F08 USB OTG PTP Camera Tethering & Import
    Attach camera -> OS USB intent -> S19 PTP Browser -> Select RAW/JPEG -> Import into Catalog Album
    happy path clicks: 4
    edge: USB permission denied, cable disconnected mid-transfer, duplicate filename skip

F09 Cloud Sync, Shared Web Gallery & Community Remix
    S06 Sign In -> Sync Outbox pushes recipes & DNG -> S15/S01 Create Share Link -> S20 Web Gallery / Remix
    happy path clicks: 5
    edge: offline edits queued in Room SyncOutbox, conflicting simultaneous edit -> auto Virtual Copy branch
```

## Components

| component | variants | states | used on |
| --- | --- | --- | --- |
| SpectrumRampedSlider | centered, zero-to-max, hue-rainbow, color-temp, tint | default, dragging-fine, modified-dot, disabled | S08, S09, S10, S11, S12 |
| InteractiveHistogram | RGB-overlay, luma, clipping-toggle | live, updating, hidden | S07, S08 |
| ToneCurveCanvas | RGB, Red, Green, Blue, Parametric | idle, dragging-node, deleting-node | S08, S10 |
| ThreeWayColorWheel | Shadows, Midtones, Highlights, Global | idle, scrubbing, fine-precision | S08 |
| BottomToolDock | scrollable-icons, subpanel-sheet, landscape-rail | collapsed, expanded, panel-open | S07..S14, S17 |
| ModelDownloadSheet | category-list, inline-banner | idle, downloading-%, verifying-sha, ready, error | S06, S09, S10, S11 |
| SyncStatusBadge | idle, uploading, offline-queued, conflict | compact, expanded-drawer | S01, S06, S20 |
| MediaTimelineScrubber | video-trim, reel-clips, frame-filmstrip | playing, paused, trimming | S07, S17, S18 |

## Inferred data model

```
UserAccount       id, email, display_name, avatar_url, tier, ai_credits, created_at
CatalogAsset      id, user_id, uri_or_object_key, media_type (photo|video|dng), width, height, duration_ms, rating, flag, exif_json, clip_embedding_blob, c2pa_manifest_id, deleted_at
EditRecipeRecord  asset_id, recipe_json, active_version_id, revision, dirty_sync, updated_at
MaskLayerRecord   id, asset_id, parent_layer_id, kind, confidence, local_recipe_json, order_index
VirtualCopyRecord id, source_asset_id, copy_name, recipe_json, created_at
AlbumRecord       id, folder_id, name, cover_asset_id, share_slug, is_public, created_at
SyncOutboxJob     id, entity_type, entity_id, op, payload_json, attempts, last_error, created_at
ReelProject       id, title, clips_json, audio_track_id, aspect_ratio, preset_id, updated_at
```

Relationships: `UserAccount 1-n CatalogAsset`, `CatalogAsset 1-1 EditRecipeRecord`, `CatalogAsset 1-n VirtualCopyRecord`, `CatalogAsset m-n AlbumRecord`, `CatalogAsset 1-n MaskLayerRecord`.

## Feature matrix

See `CleanLightroom/replica/features.csv`. Run `python .agent/skills/replica-diff/parity.py CleanLightroom/replica/features.csv` for live weighted progress.

## Out of scope (cannot or should not be cloned)

- Proprietary Adobe Creative Cloud CDN sync endpoints (`*.adobe.io`), Sensei model weights download endpoints, Adobe IMS SSO, or Creative Cloud storage quotas.
- Proprietary `.so` native libraries (`libLrAndroid.so`, `libLiteRt.so`, `libadobe_c2pa.so`, `libwfsqlite.so`) and bundled Lua UI scripts.
- Adobe Stock / licensed tutorial photographer photos and proprietary royalty-free music tracks from the APK (replaced by open-license assets and user media).

## Size

Screens: 20 canonical workflows (`102` reference screenshots across 20 UI folders). Flows: 9 end-to-end journeys. Entities: 8 primary relational tables + sync outbox. Hard parts: Media3 GPU video shader pipeline, USB MTP/PTP RAW import, multi-frame HDR/Panorama alignment, on-device extended ONNX (CLIP, SR, Portrait parsing, Wires/Reflections), cryptographic C2PA signing, offline-first conflict-safe sync backend. Size: **XL**.
