-- Caspior AII Optional Cloud Memory Schema (Supabase / PostgreSQL Free Tier)
-- Run inside Supabase SQL Editor when you are ready for cloud memory sync.

create table if not exists public.caspior_memories (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  category text not null default 'general',
  fact text not null,
  source_persona text not null default 'shared',
  created_at timestamptz not null default now()
);

create table if not exists public.caspior_mood_timeline (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  emotional_state text not null,
  life_phase text not null default 'general',
  ui_mode text not null default 'chat',
  created_at timestamptz not null default now()
);

create table if not exists public.caspior_scheduled_tasks (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null,
  title text not null,
  note text,
  trigger_at timestamptz not null,
  status text not null default 'pending',
  created_at timestamptz not null default now()
);

alter table public.caspior_memories enable row level security;
alter table public.caspior_mood_timeline enable row level security;
alter table public.caspior_scheduled_tasks enable row level security;

create policy "own_memories" on public.caspior_memories for all using (auth.uid() = user_id);
create policy "own_moods" on public.caspior_mood_timeline for all using (auth.uid() = user_id);
create policy "own_tasks" on public.caspior_scheduled_tasks for all using (auth.uid() = user_id);
