# Launch Plan: StudioRAW (`/replica-launch`)

## Pre-Launch Checklist
1. Finish final trademark, domain (`studioraw.*`), and Play Store name checks manually before commercial spend.
2. Replace `http://10.0.2.2:8000/v1/models` default dev base URL in `ModelRegistry.kt` with your production HTTPS release CDN (GitHub Releases / Hugging Face / R2) and verify SHA-256 digests.
3. Configure live `.env.local` secrets (`CLEANLR_JWT_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `CLEANLR_S3_*`, `GOOGLE_OAUTH_CLIENT_ID`).
4. Build signed release bundle (`bundleRelease`) and test on at least 2 physical Android phones (verifying USB-C OTG PTP camera tethering, 4K Media3 video/Reels export, and 3-bracket HDR / Panorama camera capture).
5. Upload privacy policy & terms URLs listing every data processor (hosting, S3/R2, Stripe, Google OAuth).

## Channels & First 10 Users
- Closed Android beta track on Google Play Console (10 photographers shooting RAW + USB OTG).
- Honest technical launch post leading with offline-first architecture, on-device ONNX model modularity, and C2PA provenance (no synthetic testimonials or competitor bashing).
- Collect real feedback and bug reports via `replica/bugs.md`.
