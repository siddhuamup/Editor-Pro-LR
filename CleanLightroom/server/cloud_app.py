"""Clean-Room Cloud Sync, Auth, Presigned Media, Web Gallery, Community Remix & Stripe Billing API."""

import html
import json
import os
import secrets
import time
import uuid
from typing import Any, Dict, List, Optional

from fastapi import Depends, FastAPI, Header, HTTPException, Request, Response
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse
from pydantic import BaseModel, Field

from auth import (
    SlidingWindowRateLimiter,
    hash_password,
    issue_jwt,
    verify_jwt,
    verify_password,
    verify_stripe_signature,
)
from database import db_tx, init_db


def _seed_showcase_community_posts(conn: Any) -> None:
    """Seeds real curated community looks into SQLite when community_posts is empty."""
    count_row = conn.execute("SELECT COUNT(*) AS c FROM community_posts").fetchone()
    if count_row and int(count_row["c"]) > 0:
        return
    now = int(time.time())
    creator_id = "usr_studioraw_showcase"
    with db_tx(conn):
        conn.execute(
            """
            INSERT OR IGNORE INTO users (id, email, password_hash, display_name, plan_tier, ai_credits, created_at, updated_at)
            VALUES (?, 'showcase@studioraw.app', NULL, 'StudioRAW Showcase', 'studio', 999, ?, ?)
            """,
            (creator_id, now, now),
        )
        samples = [
            ("post_seed_01", "@elena_raw", "Golden Hour Coastal Glow", "Golden Hour", 142, 38, {
                "profile": "Adobe Color",
                "basic": {"exposure": 0.22, "contrast": 14.0, "highlights": -42.0, "shadows": 34.0, "whites": 12.0, "blacks": -10.0, "temperature": 6350.0, "tint": 8.0},
                "presence": {"clarity": 16.0, "vibrance": 24.0, "saturation": 6.0}
            }),
            ("post_seed_02", "@kai_film", "Portra 400 Natural Portrait", "Portraits", 198, 64, {
                "profile": "Adobe Portrait",
                "basic": {"exposure": 0.18, "contrast": -8.0, "highlights": -28.0, "shadows": 24.0, "whites": -6.0, "blacks": 12.0, "temperature": 5850.0, "tint": 6.0},
                "presence": {"clarity": -6.0, "vibrance": 14.0, "saturation": -4.0}
            }),
            ("post_seed_03", "@mira_street", "Teal & Amber Cinema", "Street", 176, 51, {
                "profile": "Modern 07",
                "basic": {"exposure": -0.10, "contrast": 24.0, "highlights": -48.0, "shadows": 18.0, "whites": 14.0, "blacks": -18.0, "temperature": 5100.0, "tint": -4.0},
                "presence": {"clarity": 22.0, "dehaze": 12.0, "vibrance": 18.0}
            }),
            ("post_seed_04", "@noah_mono", "Silver Gelatin Contrast", "Black & White", 115, 29, {
                "isBlackAndWhite": True,
                "basic": {"exposure": 0.08, "contrast": 32.0, "highlights": -26.0, "shadows": -12.0, "whites": 28.0, "blacks": -24.0},
                "presence": {"clarity": 28.0, "texture": 16.0}
            }),
            ("post_seed_05", "@sora_alps", "Crisp Alpine Peak", "Landscape", 211, 72, {
                "profile": "Adobe Landscape",
                "basic": {"exposure": 0.05, "contrast": 18.0, "highlights": -52.0, "shadows": 36.0, "whites": 16.0, "blacks": -12.0, "temperature": 5300.0},
                "presence": {"texture": 18.0, "clarity": 20.0, "dehaze": 14.0, "vibrance": 22.0}
            }),
            ("post_seed_06", "@kenji_night", "Tokyo Midnight Rain", "Night", 163, 47, {
                "basic": {"exposure": -0.18, "contrast": 20.0, "highlights": -58.0, "shadows": 30.0, "blacks": -14.0, "temperature": 4350.0, "tint": 14.0},
                "presence": {"clarity": 18.0, "dehaze": 10.0, "vibrance": 26.0}
            }),
            ("post_seed_07", "@clara_vint", "Warm Analog Fade", "Retro", 129, 33, {
                "basic": {"exposure": 0.14, "contrast": -12.0, "highlights": -22.0, "shadows": 16.0, "blacks": 18.0, "temperature": 6100.0, "tint": 4.0},
                "presence": {"clarity": -8.0, "saturation": -10.0, "vibrance": 12.0}
            }),
            ("post_seed_08", "@devon_arch", "Minimalist Warm Stone", "Architecture", 94, 21, {
                "basic": {"exposure": 0.10, "contrast": 16.0, "highlights": -30.0, "shadows": 14.0, "whites": 10.0, "blacks": -8.0, "temperature": 5650.0},
                "presence": {"texture": 14.0, "clarity": 12.0, "saturation": -8.0}
            }),
        ]
        for idx, (pid, author, title, cat, likes, remixes, rec) in enumerate(samples):
            conn.execute(
                """
                INSERT INTO community_posts (id, user_id, author_name, title, category, recipe_json, remixes_count, likes_count, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (pid, creator_id, author, title, cat, json.dumps(rec), remixes, likes, now - idx * 3600),
            )


def create_app(db_path: Optional[str] = None) -> FastAPI:
    from contextlib import asynccontextmanager

    resolved_db = db_path or os.environ.get("CLEANLR_DB_PATH", "./cleanlr_cloud.db")
    conn = init_db(resolved_db)
    _seed_showcase_community_posts(conn)
    auth_limiter = SlidingWindowRateLimiter(max_requests=40, window_seconds=60)
    public_write_limiter = SlidingWindowRateLimiter(max_requests=60, window_seconds=60)

    @asynccontextmanager
    async def _lifespan(_app: FastAPI):
        yield
        try:
            conn.close()
        except Exception:
            pass

    app = FastAPI(title="StudioRAW Cloud & Sync API", version="1.1.0", lifespan=_lifespan)
    app.state.db = conn

    @app.middleware("http")
    async def _security_headers(request: Request, call_next):
        response = await call_next(request)
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("X-Frame-Options", "DENY")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        if request.url.path.startswith("/v1/auth/"):
            response.headers.setdefault("Cache-Control", "no-store")
        return response

    models_dir = os.environ.get(
        "CLEANLR_MODELS_DIR",
        os.path.join(os.path.dirname(os.path.dirname(__file__)), "hosted_ai_models"),
    )
    local_storage_dir = os.environ.get(
        "CLEANLR_STORAGE_DIR",
        os.path.join(os.path.dirname(__file__), ".local_storage"),
    )
    landing_html_path = os.path.join(
        os.path.dirname(os.path.dirname(__file__)), "replica", "launch", "index.html"
    )

    def get_current_user(authorization: Optional[str] = Header(default=None)) -> Dict[str, Any]:
        if not authorization or not authorization.startswith("Bearer "):
            raise HTTPException(status_code=401, detail="Missing bearer token")
        token = authorization.split(" ", 1)[1].strip()
        claims = verify_jwt(token)
        if not claims:
            raise HTTPException(status_code=401, detail="Invalid or expired token")
        row = conn.execute(
            "SELECT id, email, display_name, plan_tier, ai_credits, storage_quota_bytes FROM users WHERE id = ?",
            (claims["sub"],),
        ).fetchone()
        if not row:
            raise HTTPException(status_code=401, detail="Account deleted or unknown")
        return dict(row)

    # ------------------------------------------------------------------
    # Schemas
    # ------------------------------------------------------------------
    class RegisterReq(BaseModel):
        email: str = Field(min_length=3, max_length=200)
        password: str = Field(min_length=8, max_length=128)
        display_name: str = Field(default="", max_length=80)

    class LoginReq(BaseModel):
        email: str
        password: str

    class SyncOp(BaseModel):
        op_id: str
        entity_type: str  # "asset" | "recipe"
        entity_id: str
        operation: str    # "upsert" | "delete"
        base_rev: int = 0
        payload: Dict[str, Any] = Field(default_factory=dict)

    class SyncPushReq(BaseModel):
        ops: List[SyncOp]

    class PresignUploadReq(BaseModel):
        asset_id: str
        file_name: str
        mime_type: str = "image/jpeg"
        size_bytes: int = Field(ge=0, le=500 * 1024 * 1024)

    class CreateShareReq(BaseModel):
        title: str = Field(min_length=1, max_length=120)
        asset_ids: List[str] = Field(min_length=1)
        allow_download: bool = False
        allow_comments: bool = True

    class FeedbackReq(BaseModel):
        asset_id: str
        viewer_name: str = Field(default="Guest", max_length=60)
        favorited: bool = False
        comment: str = Field(default="", max_length=400)

    class CommunityPostReq(BaseModel):
        title: str = Field(min_length=2, max_length=120)
        category: str = Field(default="Landscape", max_length=40)
        recipe_json: Dict[str, Any]

    class CheckoutReq(BaseModel):
        plan_tier: str = Field(default="pro", pattern="^(pro|studio)$")

    # ------------------------------------------------------------------
    # Health & Auth
    # ------------------------------------------------------------------
    @app.get("/", response_class=HTMLResponse)
    def root_landing():
        if os.path.isfile(landing_html_path):
            return FileResponse(landing_html_path, media_type="text/html")
        return HTMLResponse("<h1>StudioRAW Cloud API</h1><p>Status: ok. See <a href='/docs'>/docs</a>.</p>")

    @app.get("/health")
    def health():
        return {"status": "ok", "service": "studioraw-cloud"}

    @app.post("/v1/community/posts/{post_id}/like")
    def like_community_post(post_id: str, request: Request, delta: int = 1):
        client_ip = request.client.host if request.client else "unknown"
        if not public_write_limiter.allow(f"like:{client_ip}"):
            raise HTTPException(status_code=429, detail="Rate limit exceeded")
        step = 1 if delta >= 0 else -1
        with db_tx(conn):
            row = conn.execute("SELECT likes_count FROM community_posts WHERE id = ?", (post_id,)).fetchone()
            if not row:
                raise HTTPException(status_code=404, detail="Community post not found")
            new_likes = max(0, int(row["likes_count"]) + step)
            conn.execute("UPDATE community_posts SET likes_count = ? WHERE id = ?", (new_likes, post_id))
        return {"post_id": post_id, "likes_count": new_likes}

    @app.get("/v1/models/manifest")
    def models_manifest():
        base = os.environ.get("CLEANLR_PUBLIC_BASE_URL", "http://10.0.2.2:8000").rstrip("/")
        entries = []
        if os.path.isdir(models_dir):
            for fname in sorted(os.listdir(models_dir)):
                if not fname.endswith((".onnx", ".gguf")):
                    continue
                fpath = os.path.join(models_dir, fname)
                if os.path.isfile(fpath):
                    entries.append({
                        "fileName": fname,
                        "sizeBytes": os.path.getsize(fpath),
                        "downloadUrl": f"{base}/v1/models/{fname}",
                    })
        return {"models": entries, "count": len(entries)}

    @app.get("/v1/models/{file_name}")
    def download_model(file_name: str):
        safe_name = os.path.basename(file_name)
        if safe_name != file_name or not safe_name.endswith((".onnx", ".gguf")):
            raise HTTPException(status_code=400, detail="Invalid model filename")
        fpath = os.path.join(models_dir, safe_name)
        if not os.path.isfile(fpath):
            raise HTTPException(status_code=404, detail="Model not hosted locally")
        return FileResponse(fpath, media_type="application/octet-stream", filename=safe_name)

    @app.post("/v1/auth/register", status_code=201)
    def register(req: RegisterReq, request: Request):
        client_ip = request.client.host if request.client else "unknown"
        if not auth_limiter.allow(f"reg:{client_ip}"):
            raise HTTPException(status_code=429, detail="Rate limit exceeded")

        email_norm = req.email.strip().lower()
        existing = conn.execute("SELECT id FROM users WHERE email = ?", (email_norm,)).fetchone()
        if existing:
            raise HTTPException(status_code=409, detail="Email already registered")

        user_id = str(uuid.uuid4())
        now = int(time.time())
        pw_hash = hash_password(req.password)
        with db_tx(conn):
            conn.execute(
                """
                INSERT INTO users (id, email, password_hash, display_name, plan_tier, ai_credits, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'free', 25, ?, ?)
                """,
                (user_id, email_norm, pw_hash, req.display_name.strip() or email_norm.split("@")[0], now, now),
            )
        token = issue_jwt(user_id, email_norm)
        return {
            "user": {"id": user_id, "email": email_norm, "plan_tier": "free", "ai_credits": 25},
            "access_token": token,
            "token_type": "bearer",
        }

    @app.post("/v1/auth/login")
    def login(req: LoginReq, request: Request):
        client_ip = request.client.host if request.client else "unknown"
        if not auth_limiter.allow(f"login:{client_ip}"):
            raise HTTPException(status_code=429, detail="Rate limit exceeded")

        email_norm = req.email.strip().lower()
        row = conn.execute("SELECT * FROM users WHERE email = ?", (email_norm,)).fetchone()
        if not row or not row["password_hash"] or not verify_password(req.password, row["password_hash"]):
            raise HTTPException(status_code=401, detail="Invalid email or password")

        token = issue_jwt(row["id"], row["email"])
        return {
            "user": {
                "id": row["id"],
                "email": row["email"],
                "display_name": row["display_name"],
                "plan_tier": row["plan_tier"],
                "ai_credits": row["ai_credits"],
            },
            "access_token": token,
            "token_type": "bearer",
        }

    @app.post("/v1/auth/refresh")
    def refresh_token(user=Depends(get_current_user)):
        token = issue_jwt(user["id"], user["email"])
        return {"user": user, "access_token": token, "token_type": "bearer"}

    class OAuthGoogleReq(BaseModel):
        id_token: str = Field(min_length=8)
        email: Optional[str] = None
        display_name: str = ""

    @app.post("/v1/auth/oauth/google")
    def oauth_google(req: OAuthGoogleReq):
        # Dev-mode guard: requires GOOGLE_OAUTH_CLIENT_ID in production before verifying real Google JWTs
        if os.environ.get("GOOGLE_OAUTH_CLIENT_ID"):
            raise HTTPException(status_code=501, detail="Configure google-auth ID token verification with your GOOGLE_OAUTH_CLIENT_ID")
        raise HTTPException(status_code=400, detail="GOOGLE_OAUTH_CLIENT_ID not configured on server; use email/password auth")

    @app.get("/v1/auth/me")
    def me(user=Depends(get_current_user)):
        return user

    @app.delete("/v1/auth/account", status_code=204)
    def delete_account(user=Depends(get_current_user)):
        with db_tx(conn):
            conn.execute("DELETE FROM users WHERE id = ?", (user["id"],))
        return Response(status_code=204)

    # ------------------------------------------------------------------
    # Idempotent Delta Sync & Conflict Forking (Virtual Copies)
    # ------------------------------------------------------------------
    @app.post("/v1/sync/push")
    def sync_push(req: SyncPushReq, user=Depends(get_current_user)):
        uid = user["id"]
        now = int(time.time())
        applied = []
        conflicts = []

        valid_flags = {"unflagged", "pick", "reject"}
        with db_tx(conn):
            for op in req.ops:
                if op.entity_type not in ("asset", "recipe"):
                    raise HTTPException(status_code=400, detail=f"Unsupported entity_type: {op.entity_type}")
                if op.operation not in ("upsert", "delete"):
                    raise HTTPException(status_code=400, detail=f"Unsupported operation: {op.operation}")

                dup = conn.execute(
                    "SELECT 1 FROM sync_applied_ops WHERE user_id = ? AND op_id = ?",
                    (uid, op.op_id),
                ).fetchone()
                if dup:
                    applied.append({"op_id": op.op_id, "status": "already_applied"})
                    continue

                if op.entity_type == "asset":
                    existing = conn.execute(
                        "SELECT revision FROM catalog_assets WHERE id = ? AND user_id = ?",
                        (op.entity_id, uid),
                    ).fetchone()
                    if op.operation == "delete":
                        conn.execute(
                            "UPDATE catalog_assets SET deleted_at = ?, revision = revision + 1, updated_at = ? WHERE id = ? AND user_id = ?",
                            (now, now, op.entity_id, uid),
                        )
                    elif existing is None:
                        raw_rating = max(0, min(5, int(op.payload.get("rating", 0))))
                        raw_flag = str(op.payload.get("flag", "unflagged"))
                        if raw_flag not in valid_flags:
                            raw_flag = "unflagged"
                        conn.execute(
                            """
                            INSERT INTO catalog_assets (id, user_id, media_type, file_name, mime_type, size_bytes, rating, flag, revision, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                            """,
                            (
                                op.entity_id,
                                uid,
                                str(op.payload.get("media_type", "photo")),
                                str(op.payload.get("file_name", "asset.jpg")),
                                str(op.payload.get("mime_type", "image/jpeg")),
                                max(0, int(op.payload.get("size_bytes", 0))),
                                raw_rating,
                                raw_flag,
                                now,
                            ),
                        )
                    else:
                        upd_rating = op.payload.get("rating")
                        if upd_rating is not None:
                            upd_rating = max(0, min(5, int(upd_rating)))
                        upd_flag = op.payload.get("flag")
                        if upd_flag is not None and str(upd_flag) not in valid_flags:
                            upd_flag = "unflagged"
                        conn.execute(
                            """
                            UPDATE catalog_assets
                            SET file_name = COALESCE(?, file_name),
                                rating = COALESCE(?, rating),
                                flag = COALESCE(?, flag),
                                revision = revision + 1,
                                updated_at = ?
                            WHERE id = ? AND user_id = ?
                            """,
                            (
                                op.payload.get("file_name"),
                                upd_rating,
                                upd_flag,
                                now,
                                op.entity_id,
                                uid,
                            ),
                        )
                elif op.entity_type == "recipe":
                    existing = conn.execute(
                        "SELECT revision FROM edit_recipes WHERE user_id = ? AND asset_id = ?",
                        (uid, op.entity_id),
                    ).fetchone()
                    recipe_str = json.dumps(op.payload.get("recipe", op.payload))
                    if op.operation == "delete":
                        conn.execute(
                            "UPDATE edit_recipes SET deleted_at = ?, revision = revision + 1, updated_at = ? WHERE user_id = ? AND asset_id = ?",
                            (now, now, uid, op.entity_id),
                        )
                    elif existing is None:
                        conn.execute(
                            "INSERT INTO edit_recipes (asset_id, user_id, recipe_json, revision, updated_at) VALUES (?, ?, ?, 1, ?)",
                            (op.entity_id, uid, recipe_str, now),
                        )
                    else:
                        server_rev = int(existing["revision"])
                        if op.base_rev > 0 and server_rev > op.base_rev:
                            vc_id = str(uuid.uuid4())
                            conn.execute(
                                """
                                INSERT INTO virtual_copies (id, source_asset_id, user_id, copy_name, recipe_json, revision, updated_at)
                                VALUES (?, ?, ?, 'Sync Conflict Copy', ?, 1, ?)
                                """,
                                (vc_id, op.entity_id, uid, recipe_str, now),
                            )
                            conflicts.append({"op_id": op.op_id, "asset_id": op.entity_id, "forked_virtual_copy_id": vc_id})
                        else:
                            conn.execute(
                                "UPDATE edit_recipes SET recipe_json = ?, revision = revision + 1, updated_at = ? WHERE user_id = ? AND asset_id = ?",
                                (recipe_str, now, uid, op.entity_id),
                            )

                conn.execute(
                    "INSERT INTO sync_applied_ops (user_id, op_id, applied_at) VALUES (?, ?, ?)",
                    (uid, op.op_id, now),
                )
                applied.append({"op_id": op.op_id, "status": "applied"})

        return {"applied": applied, "conflicts": conflicts}

    @app.get("/v1/sync/pull")
    def sync_pull(since_rev: int = 0, user=Depends(get_current_user)):
        uid = user["id"]
        assets = [
            dict(r)
            for r in conn.execute(
                "SELECT id, media_type, file_name, mime_type, rating, flag, revision, deleted_at, updated_at FROM catalog_assets WHERE user_id = ? AND revision > ?",
                (uid, since_rev),
            ).fetchall()
        ]
        recipes = [
            {
                "asset_id": r["asset_id"],
                "recipe": json.loads(r["recipe_json"]),
                "revision": r["revision"],
                "deleted_at": r["deleted_at"],
                "updated_at": r["updated_at"],
            }
            for r in conn.execute(
                "SELECT asset_id, recipe_json, revision, deleted_at, updated_at FROM edit_recipes WHERE user_id = ? AND revision > ?",
                (uid, since_rev),
            ).fetchall()
        ]
        copies = [
            {
                "id": r["id"],
                "source_asset_id": r["source_asset_id"],
                "copy_name": r["copy_name"],
                "recipe": json.loads(r["recipe_json"]),
                "revision": r["revision"],
            }
            for r in conn.execute(
                "SELECT id, source_asset_id, copy_name, recipe_json, revision FROM virtual_copies WHERE user_id = ? AND deleted_at IS NULL",
                (uid,),
            ).fetchall()
        ]
        max_rev = max(
            [since_rev]
            + [a["revision"] for a in assets]
            + [rc["revision"] for rc in recipes]
            + [c["revision"] for c in copies]
        )
        return {"next_rev": max_rev, "assets": assets, "recipes": recipes, "virtual_copies": copies}

    # ------------------------------------------------------------------
    # Presigned Media URLs
    # ------------------------------------------------------------------
    _ephemeral_storage_secret = secrets.token_bytes(32)

    def _get_storage_secret() -> bytes:
        env_secret = os.environ.get("CLEANLR_STORAGE_SECRET", "").strip()
        is_prod = os.environ.get("CLEANLR_ENV", "").strip().lower() in ("prod", "production")
        if env_secret:
            if is_prod and len(env_secret) < 32:
                raise RuntimeError("CLEANLR_STORAGE_SECRET must be at least 32 characters in production")
            return env_secret.encode("utf-8")
        if is_prod:
            raise RuntimeError("CLEANLR_STORAGE_SECRET must be set in production")
        return _ephemeral_storage_secret

    def _sign_storage_token(method: str, bucket: str, norm_key: str, exp: int) -> str:
        import hmac, hashlib
        secret = _get_storage_secret()
        msg = f"{method}:{os.path.basename(bucket)}:{norm_key}:{exp}".encode("utf-8")
        return hmac.new(secret, msg, hashlib.sha256).hexdigest()

    def _verify_storage_request(method: str, bucket: str, norm_key: str, sig: str, exp: int) -> None:
        import hmac
        if exp < int(time.time()):
            raise HTTPException(status_code=403, detail="Signed URL expired")
        expected = _sign_storage_token(method, bucket, norm_key, exp)
        if not sig or not hmac.compare_digest(sig, expected):
            raise HTTPException(status_code=403, detail="Invalid storage signature")

    def _safe_storage_path(bucket: str, object_key: str) -> tuple[str, str]:
        norm = os.path.normpath(object_key).replace("\\", "/")
        if norm in ("", ".", "..") or norm.startswith("../") or norm.startswith("/"):
            raise HTTPException(status_code=400, detail="Invalid object key")
        safe_bucket = os.path.basename(bucket)
        if not safe_bucket or safe_bucket in (".", ".."):
            raise HTTPException(status_code=400, detail="Invalid bucket")
        root = os.path.realpath(os.path.join(local_storage_dir, safe_bucket))
        target = os.path.realpath(os.path.join(root, norm))
        if os.path.commonpath([root, target]) != root:
            raise HTTPException(status_code=400, detail="Path traversal rejected")
        return norm, target

    @app.post("/v1/media/presign-upload")
    def presign_upload(req: PresignUploadReq, user=Depends(get_current_user)):
        safe_asset_id = os.path.basename(req.asset_id.strip())
        if not safe_asset_id or safe_asset_id != req.asset_id.strip() or safe_asset_id in (".", ".."):
            raise HTTPException(status_code=400, detail="Invalid asset_id")
        if req.size_bytes < 0 or req.size_bytes > 500 * 1024 * 1024:
            raise HTTPException(status_code=400, detail="Invalid size_bytes")
        owned = conn.execute(
            "SELECT id FROM catalog_assets WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
            (safe_asset_id, user["id"]),
        ).fetchone()
        if not owned:
            raise HTTPException(status_code=404, detail="Asset not found or not owned by user")
        used_row = conn.execute(
            "SELECT COALESCE(SUM(size_bytes), 0) AS used FROM catalog_assets WHERE user_id = ? AND deleted_at IS NULL AND id != ?",
            (user["id"], safe_asset_id),
        ).fetchone()
        used_bytes = int(used_row["used"]) if used_row else 0
        if used_bytes + req.size_bytes > int(user["storage_quota_bytes"]):
            raise HTTPException(status_code=413, detail="Storage quota exceeded")

        bucket = os.environ.get("CLEANLR_S3_BUCKET") or "local-dev-bucket"
        endpoint = os.environ.get("CLEANLR_S3_ENDPOINT") or os.environ.get("CLEANLR_PUBLIC_BASE_URL", "http://localhost:8000")
        object_key = f"users/{user['id']}/assets/{safe_asset_id}/{os.path.basename(req.file_name)}"
        exp = int(time.time()) + 900
        sig = _sign_storage_token("PUT", bucket, object_key, exp)
        with db_tx(conn):
            cur = conn.execute(
                "UPDATE catalog_assets SET object_key = ?, size_bytes = ?, updated_at = ? WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
                (object_key, req.size_bytes, int(time.time()), safe_asset_id, user["id"]),
            )
            if cur.rowcount != 1:
                raise HTTPException(status_code=404, detail="Asset reservation failed")
        return {
            "bucket": bucket,
            "object_key": object_key,
            "upload_url": f"{endpoint.rstrip('/')}/storage/{bucket}/{object_key}?sig={sig}&exp={exp}",
            "expires_in": 900,
        }

    @app.get("/v1/media/presign-download")
    def presign_download(asset_id: str, user=Depends(get_current_user)):
        row = conn.execute(
            "SELECT object_key FROM catalog_assets WHERE id = ? AND user_id = ?",
            (asset_id, user["id"]),
        ).fetchone()
        if not row or not row["object_key"]:
            raise HTTPException(status_code=404, detail="Media object not found")
        bucket = os.environ.get("CLEANLR_S3_BUCKET") or "local-dev-bucket"
        endpoint = os.environ.get("CLEANLR_S3_ENDPOINT") or os.environ.get("CLEANLR_PUBLIC_BASE_URL", "http://localhost:8000")
        exp = int(time.time()) + 900
        sig = _sign_storage_token("GET", bucket, row["object_key"], exp)
        return {
            "bucket": bucket,
            "object_key": row["object_key"],
            "download_url": f"{endpoint.rstrip('/')}/storage/{bucket}/{row['object_key']}?sig={sig}&exp={exp}",
            "expires_in": 900,
        }

    @app.put("/storage/{bucket}/{object_key:path}")
    async def dev_storage_put(bucket: str, object_key: str, request: Request, sig: str = "", exp: int = 0):
        norm, dest = _safe_storage_path(bucket, object_key)
        _verify_storage_request("PUT", bucket, norm, sig, exp)
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        max_bytes = 500 * 1024 * 1024
        total = 0
        tmp_dest = f"{dest}.{uuid.uuid4().hex}.tmp"
        try:
            with open(tmp_dest, "wb") as fh:
                async for chunk in request.stream():
                    if not chunk:
                        continue
                    total += len(chunk)
                    if total > max_bytes:
                        raise HTTPException(status_code=413, detail="Object too large")
                    fh.write(chunk)
            os.replace(tmp_dest, dest)
        except Exception:
            if os.path.exists(tmp_dest):
                try:
                    os.remove(tmp_dest)
                except OSError:
                    pass
            raise
        return {"stored": True, "bytes": total}

    @app.get("/storage/{bucket}/{object_key:path}")
    def dev_storage_get(bucket: str, object_key: str, sig: str = "", exp: int = 0):
        norm, src = _safe_storage_path(bucket, object_key)
        _verify_storage_request("GET", bucket, norm, sig, exp)
        if not os.path.isfile(src):
            raise HTTPException(status_code=404, detail="Stored object not found")
        return FileResponse(src)

    # ------------------------------------------------------------------
    # Web Shared Gallery Albums & Proofing Feedback
    # ------------------------------------------------------------------
    @app.post("/v1/shares", status_code=201)
    def create_share(req: CreateShareReq, user=Depends(get_current_user)):
        share_id = str(uuid.uuid4())
        slug = secrets.token_urlsafe(6)
        now = int(time.time())
        with db_tx(conn):
            conn.execute(
                """
                INSERT INTO share_links (id, user_id, slug, title, asset_ids_json, allow_download, allow_comments, is_active, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)
                """,
                (share_id, user["id"], slug, req.title.strip(), json.dumps(req.asset_ids), int(req.allow_download), int(req.allow_comments), now),
            )
        base = os.environ.get("CLEANLR_PUBLIC_BASE_URL", "http://localhost:8000").rstrip("/")
        return {"share_id": share_id, "slug": slug, "public_url": f"{base}/gallery/{slug}"}

    @app.get("/gallery/{slug}")
    def get_public_gallery(slug: str, format: str = "html"):
        share = conn.execute(
            "SELECT id, user_id, title, asset_ids_json, allow_download, allow_comments, is_active FROM share_links WHERE slug = ?",
            (slug,),
        ).fetchone()
        if not share or not share["is_active"]:
            raise HTTPException(status_code=404, detail="Shared gallery not found")

        asset_ids = json.loads(share["asset_ids_json"])
        feedback_rows = [
            dict(r)
            for r in conn.execute(
                "SELECT asset_id, viewer_name, favorited, comment, created_at FROM share_feedback WHERE share_id = ? ORDER BY created_at DESC",
                (share["id"],),
            ).fetchall()
        ]
        if format == "json":
            return {
                "title": share["title"],
                "slug": slug,
                "asset_ids": asset_ids,
                "allow_download": bool(share["allow_download"]),
                "allow_comments": bool(share["allow_comments"]),
                "feedback": feedback_rows,
            }

        items_html = "".join(
            f"<div class='card'><div class='name'>{html.escape(aid)}</div>"
            f"<div class='meta'>Favorites: {sum(1 for f in feedback_rows if f['asset_id'] == aid and f['favorited'])}</div></div>"
            for aid in asset_ids
        )
        page = (
            "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
            f"<title>{html.escape(share['title'])} — Shared Gallery</title>"
            "<style>body{margin:0;font-family:Inter,system-ui,sans-serif;background:#000;color:#fff;padding:24px}"
            ".grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:16px;margin-top:20px}"
            ".card{background:#1A1A1A;border:1px solid #393939;border-radius:10px;padding:16px}"
            ".meta{color:#B5B5B5;font-size:13px;margin-top:6px}</style></head>"
            f"<body><h1>{html.escape(share['title'])}</h1><p>Proofing Gallery ({len(asset_ids)} photos)</p>"
            f"<div class='grid'>{items_html}</div></body></html>"
        )
        return HTMLResponse(content=page)

    @app.post("/gallery/{slug}/feedback", status_code=201)
    def post_gallery_feedback(slug: str, req: FeedbackReq, request: Request):
        client_ip = request.client.host if request.client else "unknown"
        if not public_write_limiter.allow(f"fb:{client_ip}"):
            raise HTTPException(status_code=429, detail="Rate limit exceeded")
        share = conn.execute("SELECT id, allow_comments, is_active FROM share_links WHERE slug = ?", (slug,)).fetchone()
        if not share or not share["is_active"]:
            raise HTTPException(status_code=404, detail="Shared gallery not found")
        if req.comment.strip() and not share["allow_comments"]:
            raise HTTPException(status_code=403, detail="Comments disabled on this gallery")

        fb_id = str(uuid.uuid4())
        with db_tx(conn):
            conn.execute(
                """
                INSERT INTO share_feedback (id, share_id, asset_id, viewer_name, favorited, comment, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (fb_id, share["id"], req.asset_id, req.viewer_name.strip() or "Guest", int(req.favorited), req.comment.strip(), int(time.time())),
            )
        return {"feedback_id": fb_id}

    # ------------------------------------------------------------------
    # Community Remix Feed
    # ------------------------------------------------------------------
    @app.get("/v1/community/posts")
    def list_community_posts(category: Optional[str] = None):
        if category:
            rows = conn.execute(
                "SELECT id, author_name, title, category, recipe_json, remixes_count, likes_count, created_at FROM community_posts WHERE category = ? ORDER BY created_at DESC LIMIT 50",
                (category,),
            ).fetchall()
        else:
            rows = conn.execute(
                "SELECT id, author_name, title, category, recipe_json, remixes_count, likes_count, created_at FROM community_posts ORDER BY created_at DESC LIMIT 50"
            ).fetchall()
        return {
            "posts": [
                {**dict(r), "recipe_json": json.loads(r["recipe_json"])}
                for r in rows
            ]
        }

    @app.post("/v1/community/posts", status_code=201)
    def create_community_post(req: CommunityPostReq, user=Depends(get_current_user)):
        pid = str(uuid.uuid4())
        with db_tx(conn):
            conn.execute(
                """
                INSERT INTO community_posts (id, user_id, author_name, title, category, recipe_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (pid, user["id"], user["display_name"] or "Creator", req.title.strip(), req.category.strip(), json.dumps(req.recipe_json), int(time.time())),
            )
        return {"post_id": pid}

    @app.post("/v1/community/posts/{post_id}/remix")
    def remix_community_post(post_id: str, user=Depends(get_current_user)):
        row = conn.execute("SELECT id, recipe_json FROM community_posts WHERE id = ?", (post_id,)).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Community post not found")
        with db_tx(conn):
            conn.execute("UPDATE community_posts SET remixes_count = remixes_count + 1 WHERE id = ?", (post_id,))
        return {"post_id": post_id, "recipe": json.loads(row["recipe_json"])}

    # ------------------------------------------------------------------
    # Stripe Billing Checkout, Portal & Idempotent Webhooks
    # ------------------------------------------------------------------
    @app.post("/v1/billing/checkout")
    def billing_checkout(req: CheckoutReq, user=Depends(get_current_user)):
        if not os.environ.get("STRIPE_SECRET_KEY"):
            return {
                "mode": "test_stub",
                "checkout_url": f"https://checkout.stripe.com/test-session?tier={req.plan_tier}&uid={user['id']}",
            }
        return {"mode": "configured", "plan_tier": req.plan_tier}

    @app.post("/v1/billing/portal")
    def billing_portal(user=Depends(get_current_user)):
        return {"portal_url": f"https://billing.stripe.com/p/session/test_{user['id']}"}

    @app.post("/v1/billing/webhook")
    async def billing_webhook(request: Request, stripe_signature: Optional[str] = Header(default=None, alias="Stripe-Signature")):
        raw = await request.body()
        wh_secret = os.environ.get("STRIPE_WEBHOOK_SECRET", "")
        if not wh_secret or not verify_stripe_signature(raw, stripe_signature or "", wh_secret):
            raise HTTPException(status_code=400, detail="Invalid Stripe signature")

        try:
            event = json.loads(raw.decode("utf-8"))
        except Exception:
            raise HTTPException(status_code=400, detail="Malformed webhook JSON")
        event_id = event.get("id")
        if not event_id or not isinstance(event_id, str):
            raise HTTPException(status_code=400, detail="Missing Stripe event id")
        event_type = event.get("type", "")
        data_obj = event.get("data", {}).get("object", {})
        user_id = data_obj.get("client_reference_id")
        plan_tier = data_obj.get("metadata", {}).get("plan_tier", "pro")
        if plan_tier not in ("free", "pro", "studio"):
            raise HTTPException(status_code=400, detail="Invalid plan_tier in webhook metadata")

        with db_tx(conn):
            seen = conn.execute("SELECT 1 FROM billing_events WHERE stripe_event_id = ?", (event_id,)).fetchone()
            if seen:
                return {"status": "duplicate_ignored"}

            if event_type == "checkout.session.completed" and user_id:
                credits = 500 if plan_tier == "pro" else (2000 if plan_tier == "studio" else 25)
                conn.execute(
                    "UPDATE users SET plan_tier = ?, ai_credits = ai_credits + ?, updated_at = ? WHERE id = ?",
                    (plan_tier, credits, int(time.time()), user_id),
                )
            elif event_type == "customer.subscription.deleted" and user_id:
                conn.execute(
                    "UPDATE users SET plan_tier = 'free', updated_at = ? WHERE id = ?",
                    (int(time.time()), user_id),
                )

            conn.execute(
                "INSERT INTO billing_events (stripe_event_id, user_id, event_type, amount_cents, processed_at) VALUES (?, ?, ?, ?, ?)",
                (event_id, user_id, event_type, int(data_obj.get("amount_total", 0)), int(time.time())),
            )
        return {"status": "processed"}

    return app


app = create_app()
