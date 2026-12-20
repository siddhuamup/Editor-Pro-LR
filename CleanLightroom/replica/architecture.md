# Architecture: StudioRAW Mobile & Cloud (Clean-Room Parity of v11.8.15)

## Stack

| layer | choice | why |
| --- | --- | --- |
| mobile app | Kotlin + Jetpack Compose + OpenGL ES 3.0 (`CleanLightroom/app`) | Native Camera2 RAW/DNG, zero-copy FBO texture grading, Media3 surface shader integration |
| mobile DB | Android `androidx.room` (SQLite + FTS4 + vector blob) | Fast indexed library queries, 60-day Trash retention, offline-first sync queue |
| mobile AI runtime | `onnxruntime-android:1.20.0` (NNAPI/QNN/XNNPACK) | Modular on-demand quantized models without shipping proprietary `.so` runtimes |
| video & reels | `androidx.media3` (`ExoPlayer` + `Transformer` + `GlEffect`) | Hardware-decoded 4K video playback + non-destructive `EditRecipe` GLSL rendering + 9:16 export |
| USB DSLR import | Android `UsbManager` + `MtpDevice` (`usb/PtpImportManager`) | Direct OTG RAW/JPEG camera browsing without external drivers |
| C2PA credentials | Pure-Kotlin JUMBF/COSE ES256 manifest builder (Keystore EC key) | Real cryptographic provenance embedded in JPEG/PNG/DNG exports |
| backend API | Python FastAPI (`CleanLightroom/server/`) + SQLAlchemy + Alembic | Unified Python stack extending existing `flux_fill_server.py` (LAN GenAI + Cloud Sync + Web Gallery) |
| cloud DB | PostgreSQL 16 (with Row-Level Ownership checks; SQLite-compatible dev mode) | Relational sync state, idempotent conflict detection, JSONB recipes & Stripe webhook ledger |
| auth | JWT (Argon2id password hash + Refresh Token rotation + Google OAuth2 PKCE) | Clean self-hosted auth without third-party vendor lock-in |
| object storage | S3 / Cloudflare R2 / MinIO presigned PUT & GET URLs | Direct device-to-bucket RAW & proxy transfers |
| payments | Stripe Checkout + Customer Portal + idempotent webhooks (test mode first) | Pro storage/sync tiers + GenAI credit ledger |

## Schema

On-device Room SQLite mirrors cloud entities with local `dirty_sync` and `sync_outbox` tables; cloud PostgreSQL uses UUID PKs, UTC `timestamptz`, integer-cent currency, and explicit `user_id` ownership checks (see [schema.sql](file:///c:/Users/Siddhu/Desktop/apps%20testing/CleanLightroom/replica/schema.sql)).

## API Routes by Flow

| method path | does | who | input | output | flow |
| --- | --- | --- | --- | --- | --- |
| `POST /v1/auth/register` | Create user account + initial workspace | public (rate-limited) | email, password, display_name | user, access_token, refresh_token | F09 |
| `POST /v1/auth/login` | Issue JWT + refresh token | public (rate-limited) | email, password | user, tokens | F09 |
| `POST /v1/auth/oauth/google` | Verify Google ID token / PKCE & login | public | id_token | user, tokens | F09 |
| `DELETE /v1/auth/account` | Permanently delete user, recipes, share links & S3 keys | authenticated owner | confirm=true | 204 | F09 |
| `POST /v1/sync/push` | Apply idempotent delta operations from `SyncOutbox` | authenticated owner | client_id, ops[] (`upsert`/`delete` + `base_rev`) | applied[], conflicts[] (`fork_virtual_copy`) | F09 |
| `GET /v1/sync/pull` | Fetch remote changes since `cursor_rev` | authenticated owner | since_rev | next_rev, changes[] | F09 |
| `POST /v1/media/presign-upload` | Mint signed PUT URL for RAW/JPEG/MP4 backup | authenticated owner | asset_id, mime, sha256, bytes | upload_url, object_key | F09 |
| `GET /v1/media/presign-download` | Mint signed GET URL for asset | authenticated owner | asset_id | download_url | F09 |
| `POST /v1/shares` | Publish album or single asset read-only gallery link | authenticated owner | album_id / asset_ids[], allow_download, allow_comments | share_slug, public_url | F09 |
| `GET /gallery/{slug}` | Serve interactive HTML/JSON Web Gallery viewer | public (if active) | slug | album metadata + signed preview URLs | F09 |
| `POST /gallery/{slug}/feedback` | Submit proofing favorite heart or client comment | public / viewer | asset_id, favorited, author, comment | feedback_id | F09 |
| `GET /v1/community/posts` | List public remixable edits & filter tags | public / user | tag, cursor | posts[] (before/after + recipe) | F09 |
| `POST /v1/community/posts` | Publish an edit + before/after preview for remixing | authenticated owner | asset_id, title, tags, recipe_json | post_id | F09 |
| `POST /v1/billing/checkout` | Start Stripe Checkout session (Pro plan or credit pack) | authenticated owner | price_lookup_key | checkout_url | F09 |
| `POST /v1/billing/portal` | Open Stripe Customer Portal (one-click cancel/manage) | authenticated owner | — | portal_url | F09 |
| `POST /v1/billing/webhook` | Verify Stripe signature & update plan/credits | Stripe only | Stripe-Signature + event | 200 | F09 |
| `POST /v1/flux-fill` | LAN / Cloud generative fill & expand bridge | authenticated / LAN | image_base64, mask_base64, prompt | result_base64 | F03 |

Webhooks in: Stripe (`checkout.session.completed`, `customer.subscription.updated`, `customer.subscription.deleted`, `invoice.payment_failed`).
Jobs: `TrashPurgeWorker` (daily Android WorkManager: purge `TrashEntry` past 60 days), `ClipIndexWorker` (background Android WorkManager: compute `MobileCLIP` embeddings for unindexed assets), `SyncWorker` (periodic + network-connected upload/pull of `SyncOutbox`), server cleanup cron (expire stale share links & orphan S3 multipart uploads).

## The parts that bite

- **time zones**: Every timestamp stored as UTC epoch millis in Android Room and UTC `timestamptz` in Postgres; formatted in UI using device timezone. Trash 60-day expiry uses exact UTC millis (`expires_at_ms`).
- **idempotency**: Every `sync/push` mutation carries a client-generated `op_id` UUID (`unique (user_id, op_id)` on server) and every Stripe webhook stores `stripe_event_id` in `webhook_events` to drop replays cleanly.
- **races**: Simultaneous edits on two devices for the same `asset_id` check `base_rev`; if server `revision > base_rev`, server automatically saves the incoming edit as a new `VirtualCopy` (`"Sync Conflict Copy"`) so zero edits are ever lost.

## Build order

1. **Wave 1 (`Room` + `MobileCLIP` Semantic Search)**: Replace JSON-only catalog persistence in `LocalDocumentStore` with `AppDatabase` (`Room`) + automatic one-time JSON migration + CLIP embedding table & search bar.
2. **Wave 2 (`Media3` Video & Reels)**: Add `VideoEditorScreen`, `VideoGlEffect` bridging `EditRecipe` uniforms to video frames, trim/speed, `Frame Grab`, and `ReelsComposerScreen` + `Transformer` export.
3. **Wave 3 (`USB PTP` + `HDR/Pano`)**: Implement `PtpImportActivity` / `PtpImportManager` (`MtpDevice`) and 3-frame EV-bracket HDR alignment merge + Panorama stitcher in Camera.
4. **Wave 4 (`Extended AI` + `C2PA`)**: Add quantized `MobileCLIP`, `PortraitParsing`, `SuperRes`, `AiDenoise`, `DistractionRemove` (wire/reflection/dust), `OpenEyes/SmartCrop` runners + COSE/JUMBF C2PA manifest writer.
5. **Phase 5 (`FastAPI Server` + `Web Gallery`)**: Full SQLAlchemy schema, JWT/OAuth auth, delta sync, presigned media URLs, HTML Web Gallery proofing, Community Remix feed, Stripe billing & pytest suite.
6. **Phase 6–7 (`QA` -> `imgdiff` -> `Entrepreneur/Brand/Launch/Deploy`)**: Achieve 100% must-have parity & 0 `sweep.py` / `contrast.py` / `listing.py` errors.
