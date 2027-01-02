-- Run once in Supabase > SQL Editor. Items of booked carts. RLS on with no policy: only the edge function (service role) can read or write.
create table if not exists public.order_items (
  id bigserial primary key,
  created_at timestamptz not null default now(),
  customer text, job text, sku text, name text, variant text,
  price_usd numeric, qty int, shot text, y0 numeric, y1 numeric
);
create index if not exists order_items_job on public.order_items(job);
alter table public.order_items enable row level security;
