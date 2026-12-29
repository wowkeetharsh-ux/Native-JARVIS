-- JARVIS Razorpay Test Mode only.
-- Run this in Supabase SQL Editor before setting JARVIS_RAZORPAY_MODE=test.
-- These tables and RPC are intentionally isolated from production Live payment tables.

create table if not exists public.jarvis_test_payment_orders (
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
create index if not exists jarvis_test_payment_orders_user_status_created_idx
  on public.jarvis_test_payment_orders(user_id,status,created_at desc);

create table if not exists public.jarvis_test_subscriptions (
  user_id text primary key,
  plan text not null check (plan in ('month','year','lifetime')),
  status text not null default 'active',
  expires_at timestamptz,
  payment_id text not null,
  updated_at timestamptz not null default now()
);

alter table public.jarvis_test_payment_orders enable row level security;
alter table public.jarvis_test_subscriptions enable row level security;
-- No public policies. Only the Render service-role backend may access test rows.

create or replace function public.jarvis_activate_test_payment(
  p_order_id text,
  p_user_id text,
  p_payment_id text,
  p_amount_paise integer
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_order public.jarvis_test_payment_orders%rowtype;
  v_subscription public.jarvis_test_subscriptions%rowtype;
  v_days integer;
  v_expiry timestamptz;
  v_active boolean;
begin
  if coalesce(p_order_id, '') = '' or coalesce(p_user_id, '') = '' or
     coalesce(p_payment_id, '') = '' or coalesce(p_amount_paise, 0) <= 0 then
    raise exception using errcode = '22023', message = 'Payment activation arguments are incomplete.';
  end if;

  select * into v_order
  from public.jarvis_test_payment_orders
  where order_id = p_order_id
  for update;

  if not found then
    raise exception using errcode = 'P0002', message = 'JARVIS payment order was not found.';
  end if;

  if v_order.user_id <> p_user_id then
    raise exception using errcode = '42501', message = 'Payment order owner does not match the signed-in Google account.';
  end if;

  if v_order.currency <> 'INR' or v_order.amount_paise <> p_amount_paise then
    raise exception using errcode = '22023', message = 'Captured amount or currency does not match the stored order.';
  end if;

  if v_order.amount_paise <> case v_order.plan
    when 'month' then 2100
    when 'year' then 4900
    when 'lifetime' then 9900
    else -1
  end then
    raise exception using errcode = '22023', message = 'Stored amount does not match the JARVIS Premium plan.';
  end if;

  if v_order.status = 'paid' then
    if v_order.payment_id <> p_payment_id then
      raise exception using errcode = '23505', message = 'This order was already completed with a different payment.';
    end if;

    select * into v_subscription
    from public.jarvis_test_subscriptions
    where user_id = p_user_id;

    v_active := v_subscription.user_id is not null
      and v_subscription.status = 'active'
      and (v_subscription.expires_at is null or v_subscription.expires_at > now());

    return jsonb_build_object(
      'active', v_active,
      'plan', case when v_active then v_subscription.plan else '' end,
      'lifetime', v_active and v_subscription.expires_at is null,
      'expiresAtEpochMs', case
        when v_active and v_subscription.expires_at is not null
        then floor(extract(epoch from v_subscription.expires_at) * 1000)::bigint
        else null
      end
    );
  end if;

  if v_order.status <> 'created' then
    raise exception using errcode = '55000', message = 'This payment order is no longer pending.';
  end if;

  select * into v_subscription
  from public.jarvis_test_subscriptions
  where user_id = p_user_id
  for update;

  if found and v_subscription.status = 'active'
     and v_subscription.plan = 'lifetime'
     and v_subscription.expires_at is null then
    raise exception using errcode = '55000', message = 'Lifetime Premium is already active for this account.';
  end if;

  v_days := case v_order.plan when 'month' then 30 when 'year' then 365 else null end;
  if v_days is null then
    v_expiry := null;
  else
    v_expiry := greatest(coalesce(v_subscription.expires_at, now()), now()) + (v_days * interval '1 day');
  end if;

  insert into public.jarvis_test_subscriptions (
    user_id, plan, status, expires_at, payment_id, updated_at
  ) values (
    p_user_id, v_order.plan, 'active', v_expiry, p_payment_id, now()
  )
  on conflict (user_id) do update set
    plan = excluded.plan,
    status = 'active',
    expires_at = excluded.expires_at,
    payment_id = excluded.payment_id,
    updated_at = now()
  returning * into v_subscription;

  update public.jarvis_test_payment_orders
  set status = 'paid', payment_id = p_payment_id, updated_at = now()
  where order_id = p_order_id;

  return jsonb_build_object(
    'active', true,
    'plan', v_subscription.plan,
    'lifetime', v_subscription.expires_at is null,
    'expiresAtEpochMs', case
      when v_subscription.expires_at is not null
      then floor(extract(epoch from v_subscription.expires_at) * 1000)::bigint
      else null
    end
  );
end;
$$;

revoke all on function public.jarvis_activate_test_payment(text, text, text, integer) from public, anon, authenticated;
grant execute on function public.jarvis_activate_test_payment(text, text, text, integer) to service_role;
