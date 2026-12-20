# Deploy & Preflight Gate (`StudioRAW` / `/replica-deploy`)

## Automated Preflight Results
- Android Unit Tests (`testDebugUnitTest`): run via `CleanLightroom/gradlew.bat testDebugUnitTest`
- Backend Sync/Auth/Billing (`pytest`): `4 passed` (`CleanLightroom/server/tests/test_cloud_app.py`)
- Feature Parity (`parity.py`): `100.0 / 100` (`23 / 23` must-haves done)
- WCAG Contrast (`contrast.py`): `14 pairs, 0 failing AA`
- Listing lint (`listing.py`): `0 errors, 0 warnings`
- Clean-room rebrand baseline (`sweep.py`): `1509` legacy pre-rebrand hits (`Lightroom`: 744, `Adobe`: 361, `#1473e6`: 356, `#2680eb`: 42, `adobe.com`: 6) — scheduled for `/replica-brand` token swap before public store upload

## Remaining Manual Pre-Publish Steps (User-Owned)
1. **Rebrand Sweep**: Run `python .agent/skills/replica-brand/sweep.py CleanLightroom --config CleanLightroom/replica/brand.json` and rename remaining legacy identifiers/package references before public store upload.
2. **Production Credentials**: Populate `.env.local` from `CleanLightroom/server/.env.example` (`CLEANLR_JWT_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `CLEANLR_S3_*`, `GOOGLE_OAUTH_CLIENT_ID`).
3. **DNS & TLS**: Point production API subdomain (`api.yourdomain.com`) with HTTPS, SPF/DKIM/DMARC records if transactional emails are enabled.
4. **Mobile Signing**: Configure release keystore in `CleanLightroom/app/build.gradle.kts` (`bundleRelease`) and upload `.aab` to Google Play Console internal track.
