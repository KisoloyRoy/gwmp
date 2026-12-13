create table organisations (
    id         uuid primary key default gen_random_uuid(),
    name       text not null,
    time_zone  text not null default 'Asia/Kolkata',
    features   jsonb not null default '{}',
    created_at timestamptz not null default now()
);
