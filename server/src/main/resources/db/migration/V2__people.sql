create table people (
    id            uuid primary key default gen_random_uuid(),
    org_id        uuid not null references organisations(id),
    name          text not null,
    email         text not null,
    password_hash text not null,
    manager_id    uuid references people(id),
    active        boolean not null default true,
    created_at    timestamptz not null default now(),
    constraint people_email_unique unique (email),
    constraint people_email_normalised check (email = lower(btrim(email)))
);
create index people_org_idx on people(org_id);

create table activity (
    id        uuid primary key default gen_random_uuid(),
    org_id    uuid not null references organisations(id),
    actor_id  uuid references people(id),
    entity    text not null,
    entity_id uuid not null,
    action    text not null,
    before    jsonb,
    after     jsonb,
    at        timestamptz not null default now()
);
create index activity_org_entity_idx on activity(org_id, entity, entity_id);
