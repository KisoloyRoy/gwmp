# Agreed design

One application with a small shared core and switchable features. Approved on 13 December 2026.

## Intent

People do and record their daily work once, and everyone else sees it in the form they need. Greenwave uses it first; other organisations can adopt it later through settings.

**Goals:** one way of working for all roles; no double entry; new features added without rebuilding others.

**Not now:** sign-up and subscriptions, chat channels, video, billing screens, service-level timers, a rule builder.

**Failure looks like:** three tools behind one menu, or an app builder too complex to maintain.

## Decisions

| Topic | Agreed |
| --- | --- |
| Who runs it | Every record belongs to an organisation; Greenwave only at launch |
| Customisation | Admins rename and extend built-in types and create new ones |
| Default access | Own work and own teams' projects only |
| Workflows | Admins and authorised managers create templates; each project picks |
| Weekly report | All submitted entries, unreviewed ones marked |
| Architecture | Modular monolith |
| Stack | React and Spring Boot (Java), PostgreSQL |
| Release 1 | Core, tasks, meetings, reports, basic tickets, Gantt planning |

## Approaches considered

| Approach | Gain | Cost | Result |
| --- | --- | --- | --- |
| Modular monolith | One codebase and deployment | Needs discipline between features | Chosen |
| Microservices | Independent scaling | Much more to run and test | Not chosen |
| Backend platform | Faster start | Some logic tied to the platform | Not chosen |

## Core

| Record | Rules |
| --- | --- |
| Organisation | Owns every other record; holds time zone, calendar and enabled features |
| Person, group | A team is a group with a lead |
| Role, grant | Person or group + role + place in the tree; permissions only add |
| Item type | Name, fields, allowed parents, workflow, and kind: container, project or work |
| Work item | One parent; type, owner, status, dates, effort, custom values |
| Workflow | Statuses, each counting as not started, in progress, blocked, done or closed |
| Work log | Person, date, hours, note, item or none |
| Activity log | Every change: who, what, old and new value, when |

- Greenwave's levels (Unit, Customer, Plant, Project, Order and so on) are item types, not code.
- The project kind drives weekly reports; unit-level containers drive monthly reports.
- An item with no parent sits in its team's inbox. Moving it moves its hours and history.
- A grant covers everything below it. Nobody grants more than they hold.
- Rates, cost and billing need a separate permission.
- Hours and progress roll up the tree; effort weights progress, and items without effort weigh 1.
- Blocking an item requires a reason and records the date.
- Removing a status requires choosing where its items go.

## Daily work and reports

All four reports are saved filters over the same entries, plus the author's comments.

| Report | Entries | Author adds |
| --- | --- | --- |
| Daily | One person | Note, next-day plan |
| Team daily | Team members, including work with no project | Highlights, help needed |
| Weekly | One project | Status colour, recovery plan |
| Monthly | Projects of one business unit | Summary, decisions |

- Submitting saves a frozen copy. Reopening makes a new version and flags reports that used it.
- A missing daily report shows as a named gap.
- Team Lead review never blocks the weekly; lead comments appear when present.
- Templates set sections, fields, order, required flags and due time.

### What fills the daily report

- Tasks assigned to the person that are due, scheduled, in progress, blocked or overdue that day, across all projects.
- Tickets assigned to them.
- Tasks assigned from meetings, and the meetings they attend.

### Entries added by the person

| They add | Where it is recorded | Workflow it follows |
| --- | --- | --- |
| Update to an existing item | That item | The item's own |
| New project task | Chosen place in the project tree | The project's task workflow |
| New ticket | Ticket queue | Ticket workflow |
| New meeting action | That meeting | The action's task workflow |
| Other work | No project, team inbox | Basic task workflow |

The report holds no separate copy: status and hours entered there update the source item at once.

### Challenge and decline

Team Leads can act on their team members' entries, and managers on entries in their projects. This covers both automatic and manual entries.

| Action | Effect |
| --- | --- |
| Challenge | A question is attached; the person replies; the entry stays in reports, marked as challenged |
| Decline an assignment | The person is unassigned and the item returns to the team inbox |
| Decline an entry | Reason required; its status change is undone and its hours leave project totals |
| Decline a new item | The item is closed as declined |

- A declined entry stays on the person's day, marked with who declined it and why. Nothing is erased.
- The person can reply and resubmit; the lead or manager can then accept it.
- Every action is logged, and reports that already used the entry are flagged as out of date.

## Release 1 features

| Feature | Screens | Included |
| --- | --- | --- |
| Tasks | My work, board, list, item page | Comments, attachments, blockers |
| Meetings | Meeting page | Agenda, attendance, minutes; actions become tasks |
| Tickets | Queue, item page | Priority, status, escalate by hand |
| Planning | Gantt, resource load | Dependencies, auto-schedule, pinned dates, baseline, delay reason |
| Reports | My day, report list, template editor | Four levels, review, PDF export |
| Admin | People, access, types, workflows | All configuration above |

## Structure and maintenance

- A React web app and a Spring Boot (Java) server, one PostgreSQL database, and background jobs for drafts and reminders.
- Code is split into core and one folder per feature. A feature uses the core, never another feature's tables.
- Each feature registers its screens, permissions, tables and report sections in one place.
- Features react to events such as status changed.
- Organisation separation and access checks live only in the core, with tests for each role.
- Ship it packaged so it can also run on a customer's own server.

## Build order within release 1

1. Sign-in, organisation, people, access.
2. Item types, workflows, work items, activity log.
3. Work logs and the daily report; pilot with one team.
4. Team, weekly and monthly reports.
5. Meetings and tickets.
6. Planning and Gantt.

## Choices made by default

- Sign-in is email and password at first, with single sign-on later.
- One time zone per organisation; Greenwave uses IST.
- Dependencies stay within one project.
- Customer logins are ordinary Viewer grants on their own projects.
- Loading data from the three prototypes follows release 1.

## Left to the builder

Database indexes, API shapes, screen layout details and libraries not named in the build plan, within the rules above.
