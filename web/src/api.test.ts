import { expect, test } from 'vitest';
import { getMe, signOut } from './api';
import { mockApi } from './test-helpers';

test('sends the XSRF-TOKEN cookie as X-XSRF-TOKEN on writes only', async () => {
  document.cookie = 'XSRF-TOKEN=abc123; path=/';
  const { fetchMock } = mockApi({ 'DELETE /api/session': null, 'GET /api/me': { personId: 'p1' } });
  await signOut();
  await getMe();
  const writeHeaders = fetchMock.mock.calls[0][1]?.headers as Record<string, string>;
  const readHeaders = fetchMock.mock.calls[1][1]?.headers as Record<string, string>;
  expect(writeHeaders['X-XSRF-TOKEN']).toBe('abc123');
  expect(readHeaders['X-XSRF-TOKEN']).toBeUndefined();
});
