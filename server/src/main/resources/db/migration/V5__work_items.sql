create table work_items (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    parent_id  uuid references work_items(id),
    title      text not null,
    owner_id   uuid references people(id),
    created_at timestamptz not null default now(),
    constraint work_items_not_own_parent check (parent_id is null or parent_id <> id)
);
create index work_items_parent_idx on work_items (org_id, parent_id);
create index work_items_owner_idx  on work_items (org_id, owner_id);
