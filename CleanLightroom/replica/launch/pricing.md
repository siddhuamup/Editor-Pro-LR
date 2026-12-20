# Pricing Strategy: StudioRAW (`/replica-launch`)

> Pricing benchmark snapshot date: **2026-12-20** (public competitor prices change; re-verify URLs before launch).

| Tier | Who It Is For | Monthly | Annual (2 Months Free) | Key Included Features |
| --- | --- | --- | --- | --- |
| **Free (Local Core)** | Everyday & offline photographers | **$0** | **$0** | Full 9-stage GPU RAW editor, local SQLite catalog + FTS4, Pro Camera2 DNG/HDR/Pano, USB PTP import, Media3 video grading & Reels, on-device ONNX models (self-managed/sideloaded), C2PA signing |
| **Pro (Cloud + Sync)** | Working creators across devices | **$5 / mo** | **$50 / yr** | Everything in Free + managed cloud delta sync, 100 GB RAW/proxy backup, unlimited Web Proofing Galleries, Community Remix publishing, 500 GenAI cloud credits/mo |
| **Studio (High-Volume)** | Wedding, travel & commercial teams | **$12 / mo** | **$120 / yr** | Everything in Pro + 1 TB cloud storage, priority cloud GenAI fill/expand (2,000 credits/mo), custom branding on proofing galleries |

## Billing Guardrails
- **One-click cancel** through Stripe Customer Portal (`POST /v1/billing/portal`).
- **No edit lock-in**: Cancelling reverts `plan_tier` to `free` while preserving all local SQLite recipes, virtual copies, and exports forever.
- **Server-side truth**: `users.plan_tier` and `users.ai_credits` update only from signature-verified idempotent Stripe webhooks (`POST /v1/billing/webhook`).

## Stripe Products to Create (User-Owned Account)
- `studioraw_pro_monthly` (`500` cents USD recurring monthly) -> env `STRIPE_PRICE_PRO_MONTHLY`
- `studioraw_pro_annual` (`5000` cents USD recurring annual) -> env `STRIPE_PRICE_PRO_ANNUAL`
- `studioraw_studio_monthly` (`1200` cents USD recurring monthly)
- `studioraw_studio_annual` (`12000` cents USD recurring annual)
