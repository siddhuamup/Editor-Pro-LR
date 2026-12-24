"""Clean-Room Cloud Database Layer (SQLite dev / PostgreSQL schema mirror with strict owner scoping)."""

import sqlite3
import threading
from contextlib import contextmanager
from typing import Iterator

_DB_LOCK = threading.RLock()


def init_db(db_path: str) -> sqlite3.Connection:
    conn = sqlite3.connect(db_path, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    conn.execute("PRAGMA busy_timeout = 5000")
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS users (
            id TEXT PRIMARY KEY,
            email TEXT NOT NULL UNIQUE,
            password_hash TEXT,
            google_sub TEXT UNIQUE,
            display_name TEXT NOT NULL DEFAULT '',
            plan_tier TEXT NOT NULL DEFAULT 'free' CHECK (plan_tier IN ('free', 'pro', 'studio')),
            ai_credits INTEGER NOT NULL DEFAULT 25,
            storage_quota_bytes INTEGER NOT NULL DEFAULT 5368709120,
            stripe_customer_id TEXT,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS refresh_tokens (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            token_hash TEXT NOT NULL UNIQUE,
            expires_at INTEGER NOT NULL,
            revoked_at INTEGER,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS catalog_assets (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            media_type TEXT NOT NULL DEFAULT 'photo',
            file_name TEXT NOT NULL,
            mime_type TEXT NOT NULL DEFAULT 'image/jpeg',
            object_key TEXT,
            size_bytes INTEGER NOT NULL DEFAULT 0,
            rating INTEGER NOT NULL DEFAULT 0,
            flag TEXT NOT NULL DEFAULT 'unflagged',
            revision INTEGER NOT NULL DEFAULT 1,
            deleted_at INTEGER,
            updated_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_assets_user_rev ON catalog_assets(user_id, revision);

        CREATE TABLE IF NOT EXISTS edit_recipes (
            asset_id TEXT NOT NULL,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            recipe_json TEXT NOT NULL DEFAULT '{}',
            revision INTEGER NOT NULL DEFAULT 1,
            deleted_at INTEGER,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY (user_id, asset_id)
        );

        CREATE TABLE IF NOT EXISTS virtual_copies (
            id TEXT PRIMARY KEY,
            source_asset_id TEXT NOT NULL,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            copy_name TEXT NOT NULL,
            recipe_json TEXT NOT NULL DEFAULT '{}',
            revision INTEGER NOT NULL DEFAULT 1,
            deleted_at INTEGER,
            updated_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS share_links (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            slug TEXT NOT NULL UNIQUE,
            title TEXT NOT NULL,
            asset_ids_json TEXT NOT NULL DEFAULT '[]',
            allow_download INTEGER NOT NULL DEFAULT 0,
            allow_comments INTEGER NOT NULL DEFAULT 1,
            is_active INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS share_feedback (
            id TEXT PRIMARY KEY,
            share_id TEXT NOT NULL REFERENCES share_links(id) ON DELETE CASCADE,
            asset_id TEXT NOT NULL,
            viewer_name TEXT NOT NULL DEFAULT 'Guest',
            favorited INTEGER NOT NULL DEFAULT 0,
            comment TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS community_posts (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            author_name TEXT NOT NULL DEFAULT 'Creator',
            title TEXT NOT NULL,
            category TEXT NOT NULL DEFAULT 'Landscape',
            recipe_json TEXT NOT NULL,
            remixes_count INTEGER NOT NULL DEFAULT 0,
            likes_count INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS sync_applied_ops (
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            op_id TEXT NOT NULL,
            applied_at INTEGER NOT NULL,
            PRIMARY KEY (user_id, op_id)
        );

        CREATE TABLE IF NOT EXISTS billing_events (
            stripe_event_id TEXT PRIMARY KEY,
            user_id TEXT REFERENCES users(id) ON DELETE SET NULL,
            event_type TEXT NOT NULL,
            amount_cents INTEGER NOT NULL DEFAULT 0,
            currency TEXT NOT NULL DEFAULT 'usd',
            processed_at INTEGER NOT NULL
        );
        """
    )
    conn.commit()
    return conn


@contextmanager
def db_tx(conn: sqlite3.Connection) -> Iterator[sqlite3.Connection]:
    with _DB_LOCK:
        try:
            yield conn
            conn.commit()
        except Exception:
            conn.rollback()
            raise
