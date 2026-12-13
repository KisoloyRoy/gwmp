import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, test } from 'vitest';
import { SignIn } from './SignIn';
import { mockApi } from './test-helpers';

test('shows the server message when sign-in is refused', async () => {
  mockApi({ 'POST /api/session': { status: 401, detail: 'Email or password is wrong' } });
  render(<SignIn onSignedIn={() => {}} />);
  await userEvent.type(screen.getByLabelText('Email'), 'ann@a.test');
  await userEvent.type(screen.getByLabelText('Password'), 'wrong-password-here');
  await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is wrong');
});
