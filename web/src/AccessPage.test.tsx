import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, test, vi } from 'vitest';
import { AccessPage } from './AccessPage';
import { mockApi } from './test-helpers';

test('shows who has access and surfaces a refusal', async () => {
  mockApi({ 'GET /api/grants': [{ id: '1', who: 'Automation squad', role: 'Contributor', givenBy: 'Priya' }],
            'DELETE /api/grants/1': { status: 409, detail: 'The last admin cannot be removed' } });
  render(<AccessPage itemId={null} />);
  await screen.findByText('Automation squad');
  await userEvent.click(screen.getByRole('button', { name: /Remove/ }));
  expect(await screen.findByRole('alert')).toHaveTextContent('last admin');
});

test('still lists grants when the picker lists are refused', async () => {
  mockApi({
    'GET /api/grants': [{ id: '1', who: 'Automation squad', role: 'Contributor', givenBy: 'Priya' }],
    'GET /api/people': { status: 403, detail: 'You may not list people' },
  });
  render(<AccessPage itemId={null} />);
  expect(await screen.findByText('Automation squad')).toBeInTheDocument();
  expect(await screen.findByRole('alert')).toHaveTextContent('You may not list people');
});

test('gives a role to a chosen group and sends the right body', async () => {
  const { calls } = mockApi({
    'GET /api/grants': [],
    'GET /api/people': [{ id: 'p1', name: 'Priya', email: 'priya@a.test', managerId: null, active: true }],
    'GET /api/groups': [{ id: 'g1', name: 'Automation squad', kind: 'TEAM', leadId: null, memberIds: [] }],
    'GET /api/roles': [{ id: 'r1', name: 'Contributor', permissions: ['WORK_VIEW'] }],
    'POST /api/grants': { id: 'g9' },
  });
  render(<AccessPage itemId="i1" />);
  await screen.findByRole('option', { name: 'Automation squad' });
  await screen.findByRole('option', { name: 'Contributor' });
  await userEvent.selectOptions(screen.getByLabelText('Who'), 'group:g1');
  await userEvent.selectOptions(screen.getByLabelText('Role'), 'r1');
  await userEvent.click(screen.getByRole('button', { name: 'Add' }));
  await vi.waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
  expect(calls.find((c) => c.method === 'POST')?.body).toEqual({
    roleId: 'r1', personId: null, groupId: 'g1', itemId: 'i1',
  });
});

test('shows a readable alert when a success answer is not JSON', async () => {
  mockApi({
    'GET /api/grants': new Response('<html>Proxy error</html>', {
      status: 200,
      headers: { 'Content-Type': 'text/html' },
    }),
  });
  render(<AccessPage itemId={null} />);
  expect(await screen.findByRole('alert')).toHaveTextContent('unexpected response');
});
