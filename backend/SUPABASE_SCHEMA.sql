-- Run this once in the Supabase SQL editor for JARVIS OAuth and cross-device sync.
create table if not exists public.jarvis_plugin_tokens (
  user_id text not null,
  provider text not null,
  token_ciphertext text not null,
  updated_at timestamptz not null default now(),
  primary key (user_id, provider)
);
create table if not exists public.jarvis_sync_state (
  user_id text primary key,
  payload jsonb not null default '{}'::jsonb,
  updated_at timestamptz not null default now()
);
alter table public.jarvis_plugin_tokens enable row level security;
alter table public.jarvis_sync_state enable row level security;
-- Do not add public client policies. The Render backend accesses these tables
-- only with SUPABASE_SERVICE_ROLE_KEY, which must never be shipped in the APK.
