create table groups (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    name       text not null,
    kind       text not null check (kind in ('TEAM', 'CUSTOM')),
    lead_id    uuid references people(id),
    created_at timestamptz not null default now(),
    constraint groups_team_has_lead check (kind <> 'TEAM' or lead_id is not null),
    constraint groups_org_name_uk unique (org_id, name)
);

create table group_members (
    org_id    uuid not null references organisations(id),
    group_id  uuid not null references groups(id) on delete cascade,
    person_id uuid not null references people(id),
    primary key (group_id, person_id)
);

create index group_members_person_idx on group_members (org_id, person_id);
