create table public.tv_devices (
  id uuid primary key default gen_random_uuid(),
  secret_hash text not null unique,
  code text,
  code_expires timestamptz,
  paired boolean not null default false,
  last_seen timestamptz not null default now()
);
create table public.tv_commands (
  id uuid primary key default gen_random_uuid(),
  device_id uuid not null references public.tv_devices(id) on delete cascade,
  action text not null,
  args jsonb not null default '{}',
  status text not null default 'pending',
  result jsonb,
  created_at timestamptz not null default now()
);
create index on public.tv_commands (device_id, status, created_at);
-- RLS sem politicas: so o servidor (service role) acessa.
alter table public.tv_devices enable row level security;
alter table public.tv_commands enable row level security;
revoke all on public.tv_devices, public.tv_commands from anon, authenticated;
grant all on public.tv_devices, public.tv_commands to service_role;
