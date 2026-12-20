# Backend Security & Operations Checklist (`/replica-backend`)

- [x] Secrets only in env vars (`CLEANLR_JWT_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `CLEANLR_S3_*`, documented in `server/.env.example`)
- [x] Input validated with Pydantic (`cloud_app.py`) on every route
- [x] Owner authorisation checked on every read/write and tested for second-user isolation (`test_user_isolation_and_account_deletion`)
- [x] Sliding-window rate limiter active on `/v1/auth/register` and `/v1/auth/login`
- [x] Stripe webhooks verify `Stripe-Signature` HMAC-SHA256 signature and deduplicate `stripe_event_id`
- [x] Direct-to-bucket presigned URL uploads (`POST /v1/media/presign-upload`) avoiding app-server proxy bottlenecks
- [x] Cascading account deletion (`DELETE /v1/auth/account`)
- [ ] User supplies live Stripe, S3/R2, and Google OAuth credentials in `.env.local` before production launch
