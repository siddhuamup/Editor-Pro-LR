# Landing Page Copy: StudioRAW (`/replica-launch`)

## Hero
- **Headline**: Offline-first RAW photo and video lab, with zero cloud lock-in.
- **Subhead**: 9-stage GPU color grading, on-device AI masking, pro Camera2 RAW, USB-C PTP import, and Media3 video editing — all running locally on your phone with optional self-hosted sync.
- **Primary CTA**: Download Beta APK
- **Secondary CTA**: View Pricing

## The Problem
1. **Forced subscriptions & cloud dependency**: Photographers should not lose access to basic masking, HDR merge, or local catalogs when offline or cancelling a plan.
2. **Heavy, opaque AI pipelines**: Cloud-only segmentation and removal waste bandwidth, stall in the field, and upload unreleased client shoots to third-party servers.

## How It Works
1. **Import or Capture**: Browse device photos/videos, tether a DSLR/mirrorless camera via USB-C OTG (PTP), or shoot RAW DNG, 3-bracket HDR, and Panorama sweeps.
2. **Develop Non-Destructively**: Adjust Light, Tone Curves, HSL, 3-Way Color Grading, Lens Blur bokeh, ONNX AI masks, and Distraction Removal (people, wires, reflections, dust) on GPU.
3. **Export or Share**: Export JPEG, PNG, WebP, TIFF, AVIF, DNG, 1080×1920 Reels, or signed C2PA Content Credentials — optionally syncing via your own server.

## Differentiators
- **On-Device ONNX AI Suite**: Download only the quantized models you need (`BiRefNet-Lite`, `MobileSAM`, `Depth Anything V2`, `LaMa`, `MobileCLIP`, `BiSeNet`, `RealESRGAN`, `NAFNet`) — SHA-256 verified and 100% offline afterwards.
- **Real Video & Reels Grading**: Apply the same non-destructive color recipe GLSL shaders to MP4/MOV video, grab full-res still frames, and export 9:16 Reels with built-in beat tracks.
- **USB-C PTP Camera Tethering**: Browse and batch-import RAW/JPEG straight from connected cameras in the field.
- **Self-Hosted Sync & Proofing Galleries**: Run the included FastAPI server for JWT auth, conflict-safe delta sync (conflicts fork into Virtual Copies), and public client-proofing galleries.

## FAQ
- **Does StudioRAW work without an account or internet?** Yes. All catalog storage (SQLite + FTS4), editing, camera capture, USB PTP import, and downloaded ONNX models run 100% offline.
- **Can I import my existing XMP presets?** Yes. Built-in ACR-compatible XMP sidecar import/export lets you bring standard `crs:` presets directly.
- **How does cancellation work?** One-click cancel via Stripe Customer Portal; your local catalog and edits always stay intact on your device.
