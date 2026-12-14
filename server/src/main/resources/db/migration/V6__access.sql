create table roles (
    id          uuid primary key default gen_random_uuid(),
    org_id      uuid not null references organisations(id),
    name        text not null,
    permissions text[] not null default '{}',
    constraint roles_org_name_uk unique (org_id, name),
    constraint roles_known_permissions check (permissions <@ array['WORK_VIEW','WORK_CREATE','WORK_EDIT',
        'REPORT_APPROVE','MONEY_VIEW','ACCESS_MANAGE','ORG_MANAGE']::text[])
);
create table grants (
    id         uuid primary key default gen_random_uuid(),
    org_id     uuid not null references organisations(id),
    role_id    uuid not null references roles(id),
    person_id  uuid references people(id),
    group_id   uuid references groups(id),
    item_id    uuid references work_items(id),
    given_by   uuid not null references people(id),
    created_at timestamptz not null default now(),
    constraint grants_one_subject check ((person_id is null) <> (group_id is null)),
    constraint grants_no_duplicate unique nulls not distinct (org_id, role_id, person_id, group_id, item_id)
);
create index grants_person_idx on grants (org_id, person_id);
create index grants_group_idx  on grants (org_id, group_id);
create index grants_item_idx   on grants (org_id, item_id);
