"""Clean-Room Security & Auth Utilities (PBKDF2-SHA256 + HS256 JWT + Sliding Rate Limiter)."""

import base64
import hashlib
import hmac
import json
import os
import secrets
import time
from collections import defaultdict
from typing import Any, Dict, Optional


def _b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64url_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode(text + pad)


def hash_password(password: str, salt_hex: Optional[str] = None) -> str:
    salt = bytes.fromhex(salt_hex) if salt_hex else secrets.token_bytes(16)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, 120_000)
    return f"pbkdf2_sha256${salt.hex()}${dk.hex()}"


def verify_password(password: str, stored: str) -> bool:
    try:
        scheme, salt_hex, expected_hex = stored.split("$", 2)
        if scheme != "pbkdf2_sha256":
            return False
        recomputed = hash_password(password, salt_hex=salt_hex)
        return hmac.compare_digest(recomputed, stored)
    except Exception:
        return False


_EPHEMERAL_DEV_JWT_SECRET: bytes = secrets.token_bytes(32)


def get_jwt_secret() -> bytes:
    env_secret = os.environ.get("CLEANLR_JWT_SECRET", "").strip()
    is_prod = os.environ.get("CLEANLR_ENV", "").strip().lower() in ("prod", "production")
    if env_secret:
        if is_prod and len(env_secret) < 32:
            raise RuntimeError("CLEANLR_JWT_SECRET must be at least 32 characters in production")
        return env_secret.encode("utf-8")
    if is_prod:
        raise RuntimeError("CLEANLR_JWT_SECRET must be set in production")
    return _EPHEMERAL_DEV_JWT_SECRET


def issue_jwt(user_id: str, email: str, ttl_seconds: int = 3600) -> str:
    now = int(time.time())
    header = _b64url_encode(json.dumps({"alg": "HS256", "typ": "JWT"}, separators=(",", ":")).encode("utf-8"))
    payload = _b64url_encode(
        json.dumps(
            {"sub": user_id, "email": email, "iat": now, "exp": now + ttl_seconds},
            separators=(",", ":"),
        ).encode("utf-8")
    )
    signing_input = f"{header}.{payload}".encode("ascii")
    sig = hmac.new(get_jwt_secret(), signing_input, hashlib.sha256).digest()
    return f"{header}.{payload}.{_b64url_encode(sig)}"


def verify_jwt(token: str) -> Optional[Dict[str, Any]]:
    try:
        parts = token.split(".")
        if len(parts) != 3:
            return None
        header_b64, payload_b64, sig_b64 = parts
        header = json.loads(_b64url_decode(header_b64).decode("utf-8"))
        if header.get("alg") != "HS256":
            return None
        signing_input = f"{header_b64}.{payload_b64}".encode("ascii")
        expected_sig = hmac.new(get_jwt_secret(), signing_input, hashlib.sha256).digest()
        if not hmac.compare_digest(_b64url_encode(expected_sig), sig_b64):
            return None
        payload = json.loads(_b64url_decode(payload_b64).decode("utf-8"))
        if int(payload.get("exp", 0)) < int(time.time()):
            return None
        return payload
    except Exception:
        return None


def verify_stripe_signature(
    payload_bytes: bytes,
    sig_header: str,
    secret: str,
    tolerance_seconds: int = 300,
) -> bool:
    if not secret or not sig_header:
        return False
    parts = {}
    for item in sig_header.split(","):
        if "=" in item:
            k, v = item.strip().split("=", 1)
            parts[k] = v
    ts = parts.get("t")
    v1 = parts.get("v1")
    if not ts or not v1:
        return False
    try:
        ts_int = int(ts)
    except ValueError:
        return False
    if tolerance_seconds > 0 and abs(int(time.time()) - ts_int) > tolerance_seconds:
        return False
    signed_payload = f"{ts}.".encode("utf-8") + payload_bytes
    expected = hmac.new(secret.encode("utf-8"), signed_payload, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, v1)


class SlidingWindowRateLimiter:
    def __init__(self, max_requests: int = 30, window_seconds: int = 60, max_keys: int = 10_000):
        import threading

        self.max_requests = max_requests
        self.window_seconds = window_seconds
        self.max_keys = max_keys
        self._hits: Dict[str, list] = defaultdict(list)
        self._lock = threading.Lock()

    def allow(self, key: str) -> bool:
        now = time.time()
        cutoff = now - self.window_seconds
        with self._lock:
            if len(self._hits) > self.max_keys:
                stale = [k for k, ts_list in self._hits.items() if not ts_list or ts_list[-1] <= cutoff]
                for k in stale:
                    del self._hits[k]
            recent = [t for t in self._hits[key] if t > cutoff]
            if len(recent) >= self.max_requests:
                self._hits[key] = recent
                return False
            recent.append(now)
            self._hits[key] = recent
            return True
