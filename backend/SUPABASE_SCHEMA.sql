-- Run this once in the Supabase SQL editor for JARVIS OAuth and cross-device sync.

-- Verified Google accounts. user_id is Google's stable `sub`, not an email address.
create table if not exists public.jarvis_users (
  user_id text primary key,
  email text not null unique,
  display_name text not null default '',
  picture_url text not null default '',
  last_login_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table public.jarvis_users enable row level security;
-- No public policies. Only the Render service-role backend may read or write account records.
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

-- J.A.R.V.I.S one-time Premium subscriptions. user_id is a per-install device UUID.
create table if not exists public.jarvis_payment_orders (
  order_id text primary key,
  user_id text not null,
  plan text not null check (plan in ('month','year','lifetime')),
  amount_paise integer not null,
  currency text not null default 'INR',
  status text not null default 'created',
  payment_id text unique,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists jarvis_payment_orders_user_idx on public.jarvis_payment_orders(user_id);
create table if not exists public.jarvis_subscriptions (
  user_id text primary key,
  plan text not null check (plan in ('month','year','lifetime')),
  status text not null default 'active',
  expires_at timestamptz,
  payment_id text not null,
  updated_at timestamptz not null default now()
);
alter table public.jarvis_payment_orders enable row level security;
alter table public.jarvis_subscriptions enable row level security;
-- No public policies: only the Render service-role backend may access payment rows.
