-- Clean-Room Cloud PostgreSQL Schema (mirrored locally in Android Room SQLite)
-- All timestamps in UTC (timestamptz); all monetary amounts in integer cents.

create table users (
  id uuid primary key default gen_random_uuid(),
  email text not null unique,
  password_hash text,
  google_sub text unique,
  display_name text not null default '',
  plan_tier text not null default 'free' check (plan_tier in ('free', 'pro', 'studio')),
  ai_credits integer not null default 25 check (ai_credits >= 0),
  storage_quota_bytes bigint not null default 5368709120,
  stripe_customer_id text unique,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table refresh_tokens (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references users(id) on delete cascade,
  token_hash text not null unique,
  device_name text not null default '',
  expires_at timestamptz not null,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);
create index idx_refresh_tokens_user on refresh_tokens (user_id, expires_at);

create table folders (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  name text not null,
  revision bigint not null default 1,
  deleted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index idx_folders_user on folders (user_id, deleted_at);

create table albums (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  folder_id uuid references folders(id) on delete set null,
  name text not null,
  cover_asset_id uuid,
  revision bigint not null default 1,
  deleted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index idx_albums_user on albums (user_id, folder_id, deleted_at);

create table catalog_assets (
  id uuid primary key,
  user_id uuid not null references users(id) on delete cascade,
  media_type text not null default 'photo' check (media_type in ('photo', 'dng', 'video')),
  file_name text not null,
  mime_type text not null,
  object_key text,
  preview_object_key text,
  size_bytes bigint not null default 0,
  width integer not null default 0,
  height integer not null default 0,
  duration_ms bigint not null default 0,
  rating smallint not null default 0 check (rating between 0 and 5),
  flag text not null default 'unflagged' check (flag in ('unflagged', 'picked', 'rejected')),
  exif_json jsonb not null default '{}',
  c2pa_manifest_id text,
  revision bigint not null default 1,
  deleted_at timestamptz,
  trash_expires_at timestamptz,
  captured_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index idx_assets_user_active on catalog_assets (user_id, deleted_at, updated_at desc);
create index idx_assets_rating_flag on catalog_assets (user_id, rating, flag);

create table album_assets (
  album_id uuid not null references albums(id) on delete cascade,
  asset_id uuid not null references catalog_assets(id) on delete cascade,
  user_id uuid not null references users(id) on delete cascade,
  sort_order integer not null default 0,
  added_at timestamptz not null default now(),
  primary key (album_id, asset_id)
);
create index idx_album_assets_asset on album_assets (asset_id);

create table edit_recipes (
  asset_id uuid primary key references catalog_assets(id) on delete cascade,
  user_id uuid not null references users(id) on delete cascade,
  recipe_json jsonb not null default '{}',
  active_version_id uuid,
  revision bigint not null default 1,
  updated_at timestamptz not null default now()
);

create table virtual_copies (
  id uuid primary key,
  source_asset_id uuid not null references catalog_assets(id) on delete cascade,
  user_id uuid not null references users(id) on delete cascade,
  copy_name text not null,
  recipe_json jsonb not null default '{}',
  revision bigint not null default 1,
  deleted_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index idx_vc_source on virtual_copies (source_asset_id, deleted_at);

create table share_links (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references users(id) on delete cascade,
  slug text not null unique,
  album_id uuid references albums(id) on delete cascade,
  title text not null,
  allow_download boolean not null default false,
  allow_comments boolean not null default true,
  is_active boolean not null default true,
  expires_at timestamptz,
  created_at timestamptz not null default now()
);
create index idx_share_links_user on share_links (user_id, is_active);

create table share_feedback (
  id uuid primary key default gen_random_uuid(),
  share_id uuid not null references share_links(id) on delete cascade,
  asset_id uuid not null references catalog_assets(id) on delete cascade,
  viewer_name text not null default 'Guest',
  favorited boolean not null default false,
  comment text not null default '',
  created_at timestamptz not null default now()
);
create index idx_share_feedback_share on share_feedback (share_id, asset_id);

create table community_posts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references users(id) on delete cascade,
  title text not null,
  category text not null default 'Landscape',
  before_preview_key text,
  after_preview_key text,
  recipe_json jsonb not null,
  remixes_count integer not null default 0,
  likes_count integer not null default 0,
  created_at timestamptz not null default now()
);
create index idx_community_category on community_posts (category, created_at desc);

create table sync_applied_ops (
  user_id uuid not null references users(id) on delete cascade,
  op_id uuid not null,
  applied_at timestamptz not null default now(),
  primary key (user_id, op_id)
);

create table billing_events (
  stripe_event_id text primary key,
  user_id uuid references users(id) on delete set null,
  event_type text not null,
  amount_cents integer not null default 0,
  currency text not null default 'usd',
  processed_at timestamptz not null default now()
);
