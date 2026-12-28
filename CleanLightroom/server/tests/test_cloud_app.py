import asyncio
import hashlib
import hmac
import json
import sys
import time
from pathlib import Path
from typing import Dict, Optional, Tuple

SERVER_DIR = Path(__file__).resolve().parents[1]
if str(SERVER_DIR) not in sys.path:
    sys.path.insert(0, str(SERVER_DIR))

from cloud_app import create_app


class AsgiResp:
    def __init__(self, status: int, body: bytes):
        self.status_code = status
        self.content = body
        self.text = body.decode("utf-8", errors="replace")

    def json(self):
        return json.loads(self.text)


class LocalAsgiClient:
    """Zero-external-dependency ASGI test client exercising full FastAPI routing, DI, and Pydantic validation."""

    def __init__(self, app):
        self.app = app

    def request(
        self,
        method: str,
        path: str,
        json_body=None,
        content: Optional[bytes] = None,
        headers: Optional[Dict[str, str]] = None,
    ) -> AsgiResp:
        body_bytes = content if content is not None else (json.dumps(json_body).encode("utf-8") if json_body is not None else b"")
        hdr_list = [(b"content-type", b"application/json")]
        if headers:
            for k, v in headers.items():
                hdr_list.append((k.lower().encode("ascii"), v.encode("utf-8")))

        raw_path, _, query = path.partition("?")
        scope = {
            "type": "http",
            "asgi": {"version": "3.0"},
            "http_version": "1.1",
            "method": method.upper(),
            "path": raw_path,
            "raw_path": raw_path.encode("ascii"),
            "query_string": query.encode("ascii"),
            "headers": hdr_list,
            "client": ("127.0.0.1", 50000),
            "server": ("testserver", 80),
        }

        async def _run() -> Tuple[int, bytes]:
            sent_request = False
            status_code = 500
            chunks = []

            async def receive():
                nonlocal sent_request
                if not sent_request:
                    sent_request = True
                    return {"type": "http.request", "body": body_bytes, "more_body": False}
                return {"type": "http.disconnect"}

            async def send(message):
                nonlocal status_code
                if message["type"] == "http.response.start":
                    status_code = int(message["status"])
                elif message["type"] == "http.response.body":
                    chunks.append(message.get("body", b""))

            await self.app(scope, receive, send)
            return status_code, b"".join(chunks)

        status, raw = asyncio.run(_run())
        return AsgiResp(status, raw)

    def get(self, path: str, headers=None) -> AsgiResp:
        return self.request("GET", path, headers=headers)

    def post(self, path: str, json=None, content=None, headers=None) -> AsgiResp:
        return self.request("POST", path, json_body=json, content=content, headers=headers)

    def delete(self, path: str, headers=None) -> AsgiResp:
        return self.request("DELETE", path, headers=headers)


def _make_client(tmp_path) -> LocalAsgiClient:
    db_file = tmp_path / "test_cloud.db"
    return LocalAsgiClient(create_app(str(db_file)))


def _register_and_header(client: LocalAsgiClient, email: str):
    resp = client.post("/v1/auth/register", json={"email": email, "password": "StrongPassword123!", "display_name": "Tester"})
    assert resp.status_code == 201
    token = resp.json()["access_token"]
    uid = resp.json()["user"]["id"]
    return uid, {"Authorization": f"Bearer {token}"}


def test_user_isolation_and_account_deletion(tmp_path):
    client = _make_client(tmp_path)
    _, hdr_a = _register_and_header(client, "alice@example.com")
    _, hdr_b = _register_and_header(client, "bob@example.com")

    push_a = client.post(
        "/v1/sync/push",
        headers=hdr_a,
        json={
            "ops": [
                {
                    "op_id": "op-1",
                    "entity_type": "asset",
                    "entity_id": "asset-alice-1",
                    "operation": "upsert",
                    "payload": {"file_name": "secret_alice.dng", "rating": 5},
                }
            ]
        },
    )
    assert push_a.status_code == 200

    # Bob must receive zero of Alice's private assets
    pull_b = client.get("/v1/sync/pull", headers=hdr_b)
    assert pull_b.status_code == 200
    assert pull_b.json()["assets"] == []

    # Idempotent op replay must not duplicate
    replay_a = client.post(
        "/v1/sync/push",
        headers=hdr_a,
        json={"ops": [{"op_id": "op-1", "entity_type": "asset", "entity_id": "asset-alice-1", "operation": "upsert", "payload": {}}]},
    )
    assert replay_a.json()["applied"][0]["status"] == "already_applied"

    # Account deletion cascades and revokes token
    del_resp = client.delete("/v1/auth/account", headers=hdr_a)
    assert del_resp.status_code == 204
    assert client.get("/v1/auth/me", headers=hdr_a).status_code == 401


def test_sync_conflict_forks_virtual_copy(tmp_path):
    client = _make_client(tmp_path)
    _, hdr = _register_and_header(client, "editor@example.com")

    client.post(
        "/v1/sync/push",
        headers=hdr,
        json={"ops": [{"op_id": "op-r1", "entity_type": "recipe", "entity_id": "photo-1", "operation": "upsert", "base_rev": 0, "payload": {"exposure": 0.5}}]},
    )
    client.post(
        "/v1/sync/push",
        headers=hdr,
        json={"ops": [{"op_id": "op-r2", "entity_type": "recipe", "entity_id": "photo-1", "operation": "upsert", "base_rev": 1, "payload": {"exposure": 1.2}}]},
    )
    conflict_res = client.post(
        "/v1/sync/push",
        headers=hdr,
        json={"ops": [{"op_id": "op-r3", "entity_type": "recipe", "entity_id": "photo-1", "operation": "upsert", "base_rev": 1, "payload": {"exposure": -0.8}}]},
    )
    assert len(conflict_res.json()["conflicts"]) == 1
    pull = client.get("/v1/sync/pull", headers=hdr).json()
    assert len(pull["virtual_copies"]) == 1
    assert pull["virtual_copies"][0]["copy_name"] == "Sync Conflict Copy"


def test_shared_web_gallery_and_community_remix(tmp_path):
    client = _make_client(tmp_path)
    _, hdr = _register_and_header(client, "creator@example.com")

    share_res = client.post(
        "/v1/shares",
        headers=hdr,
        json={"title": "Sunset Proofing", "asset_ids": ["a1", "a2"], "allow_comments": True},
    )
    assert share_res.status_code == 201
    slug = share_res.json()["slug"]

    fb = client.post(f"/gallery/{slug}/feedback", json={"asset_id": "a1", "viewer_name": "Client", "favorited": True, "comment": "Love frame 1"})
    assert fb.status_code == 201
    html_res = client.get(f"/gallery/{slug}")
    assert html_res.status_code == 200
    assert "Sunset Proofing" in html_res.text

    post_res = client.post("/v1/community/posts", headers=hdr, json={"title": "Moody Teal", "category": "Portrait", "recipe_json": {"contrast": 22}})
    assert post_res.status_code == 201
    pid = post_res.json()["post_id"]
    remix = client.post(f"/v1/community/posts/{pid}/remix", headers=hdr)
    assert remix.status_code == 200
    assert remix.json()["recipe"]["contrast"] == 22


def test_stripe_webhook_signature_and_idempotency(tmp_path, monkeypatch):
    monkeypatch.setenv("STRIPE_WEBHOOK_SECRET", "whsec_test_secret_123")
    client = _make_client(tmp_path)
    uid, hdr = _register_and_header(client, "pro@example.com")

    event = {
        "id": "evt_test_101",
        "type": "checkout.session.completed",
        "data": {"object": {"client_reference_id": uid, "amount_total": 999, "metadata": {"plan_tier": "pro"}}},
    }
    raw = json.dumps(event).encode("utf-8")
    ts = str(int(time.time()))
    sig = hmac.new(b"whsec_test_secret_123", f"{ts}.".encode("utf-8") + raw, hashlib.sha256).hexdigest()

    bad = client.post("/v1/billing/webhook", content=raw, headers={"Stripe-Signature": f"t={ts},v1=deadbeef"})
    assert bad.status_code == 400

    ok = client.post("/v1/billing/webhook", content=raw, headers={"Stripe-Signature": f"t={ts},v1={sig}"})
    assert ok.status_code == 200
    assert ok.json()["status"] == "processed"

    replay = client.post("/v1/billing/webhook", content=raw, headers={"Stripe-Signature": f"t={ts},v1={sig}"})
    assert replay.json()["status"] == "duplicate_ignored"

    me = client.get("/v1/auth/me", headers=hdr).json()
    assert me["plan_tier"] == "pro"
    assert me["ai_credits"] == 525


def test_model_manifest_and_traversal_guard(tmp_path):
    client = _make_client(tmp_path)
    man = client.get("/v1/models/manifest")
    assert man.status_code == 200
    body = man.json()
    assert body["count"] >= 9
    names = {m["fileName"] for m in body["models"]}
    assert "birefnet_lite_fp16.onnx" in names
    assert "depth_anything_v2_small_fp16.onnx" in names
    assert "lama_fp16.onnx" in names
    assert "teed_biped_fp32.onnx" in names
    assert "ldc_biped_fp32.onnx" in names

    bad = client.get("/v1/models/..%2Fcloud_app.py")
    assert bad.status_code in (400, 404)


def test_refresh_and_local_media_storage_roundtrip(tmp_path):
    client = _make_client(tmp_path)
    _, hdr = _register_and_header(client, "sync@example.com")

    refreshed = client.post("/v1/auth/refresh", headers=hdr)
    assert refreshed.status_code == 200
    assert refreshed.json()["access_token"]

    client.post(
        "/v1/sync/push",
        headers=hdr,
        json={"ops": [{"op_id": "op-m1", "entity_type": "asset", "entity_id": "asset-m1", "operation": "upsert", "payload": {"file_name": "test.dng"}}]},
    )
    up = client.post(
        "/v1/media/presign-upload",
        headers=hdr,
        json={"asset_id": "asset-m1", "file_name": "test.dng", "mime_type": "image/x-adobe-dng", "size_bytes": 12},
    )
    assert up.status_code == 200
    obj_key = up.json()["object_key"]
    bucket = up.json()["bucket"]
    upload_query = up.json()["upload_url"].split("?", 1)[1]

    unsigned_put = client.request("PUT", f"/storage/{bucket}/{obj_key}", content=b"RAW_TEST_DNG")
    assert unsigned_put.status_code == 403

    put_res = client.request("PUT", f"/storage/{bucket}/{obj_key}?{upload_query}", content=b"RAW_TEST_DNG")
    assert put_res.status_code == 200
    assert put_res.json()["bytes"] == 12

    dl = client.get("/v1/media/presign-download?asset_id=asset-m1", headers=hdr)
    assert dl.status_code == 200
    download_query = dl.json()["download_url"].split("?", 1)[1]
    unsigned_get = client.get(f"/storage/{bucket}/{obj_key}")
    assert unsigned_get.status_code == 403
    get_res = client.get(f"/storage/{bucket}/{obj_key}?{download_query}")
    assert get_res.status_code == 200
    assert get_res.content == b"RAW_TEST_DNG"

