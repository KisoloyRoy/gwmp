import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, test } from 'vitest';
import { Landing } from './Landing';
import type { Me } from './api';
import { mockApi } from './test-helpers';

const me: Me = { personId: 'p1', orgId: 'o1', name: 'Ann', email: 'ann@a.test', managerId: null };
const people = [
  { id: 'p1', name: 'Ann', email: 'ann@a.test', managerId: null, active: true },
  { id: 'p2', name: 'Bob', email: 'bob@a.test', managerId: null, active: false },
];
const groups = [{ id: 'g1', name: 'Automation squad', kind: 'TEAM', leadId: null, memberIds: [] }];

test('renders the header, name and navigation', async () => {
  mockApi({});
  render(<Landing me={me} onSignOut={() => {}} />);
  expect(screen.getByRole('heading', { name: 'Work Management' })).toBeInTheDocument();
  expect(screen.getByText(/Signed in as Ann/)).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  const nav = screen.getByRole('navigation', { name: 'Main' });
  expect(within(nav).getByRole('button', { name: 'Home' })).toBeInTheDocument();
  expect(within(nav).getByRole('button', { name: 'Access' })).toBeInTheDocument();
  await screen.findAllByText(/No people yet/);
});

test('home lists people and groups', async () => {
  mockApi({ 'GET /api/people': people, 'GET /api/groups': groups });
  render(<Landing me={me} onSignOut={() => {}} />);
  expect(await screen.findByText(/Bob/)).toHaveTextContent('inactive');
  expect(screen.getByText(/Ann \(ann@a.test\)/)).not.toHaveTextContent('inactive');
  expect(await screen.findByText(/Automation squad/)).toHaveTextContent('Team');
});

test('shows an error in the card that failed', async () => {
  mockApi({ 'GET /api/people': { status: 403, detail: 'You may not list people' }, 'GET /api/groups': groups });
  render(<Landing me={me} onSignOut={() => {}} />);
  expect(await screen.findByRole('alert')).toHaveTextContent('You may not list people');
  expect(await screen.findByText(/Automation squad/)).toBeInTheDocument();
});

test('shows empty states', async () => {
  mockApi({ 'GET /api/people': [], 'GET /api/groups': [] });
  render(<Landing me={me} onSignOut={() => {}} />);
  expect(await screen.findByText('No people yet.')).toBeInTheDocument();
  expect(await screen.findByText('No teams or groups yet.')).toBeInTheDocument();
});

test('Access shows the access page and Home returns', async () => {
  mockApi({
    'GET /api/grants': [{ id: '1', who: 'Automation squad', role: 'Contributor', givenBy: 'Priya' }],
  });
  render(<Landing me={me} onSignOut={() => {}} />);
  await userEvent.click(screen.getByRole('button', { name: 'Access' }));
  expect(await screen.findByText('Contributor')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Home' }));
  expect(await screen.findByRole('heading', { name: 'People' })).toBeInTheDocument();
});
