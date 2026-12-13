import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, test } from 'vitest';
import { App } from './App';
import { mockApi } from './test-helpers';

test('fetches the CSRF cookie before the first write (sign-in)', async () => {
  const { calls } = mockApi({
    'GET /api/me': { status: 401, detail: 'Sign in required' },
    'GET /api/csrf': null,
    'POST /api/session': { personId: 'p1', orgId: 'o1', name: 'Ann', email: 'ann@a.test', managerId: null },
  });
  render(<App />);
  await userEvent.type(await screen.findByLabelText('Email'), 'ann@a.test');
  await userEvent.type(screen.getByLabelText('Password'), 'correct-horse-battery');
  await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
  await screen.findByText(/Signed in as Ann/);
  const order = calls.map((c) => `${c.method} ${c.path}`);
  const csrfAt = order.indexOf('GET /api/csrf');
  expect(csrfAt).toBeGreaterThanOrEqual(0);
  expect(csrfAt).toBeLessThan(order.indexOf('POST /api/session'));
});
