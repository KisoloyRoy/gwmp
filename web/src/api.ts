// The only module that talks to the server. Screens never call fetch directly.
// The server owns every permission check; this file only sends requests and
// passes the server's messages back to the screens.

export type Me = {
  personId: string;
  orgId: string;
  name: string;
  email: string;
  managerId: string | null;
};

export type Grant = { id: string; who: string; role: string; givenBy: string };

export type Person = {
  id: string;
  name: string;
  email: string;
  managerId: string | null;
  active: boolean;
};

export type Group = {
  id: string;
  name: string;
  kind: 'TEAM' | 'CUSTOM';
  leadId: string | null;
  memberIds: string[];
};

export type Role = { id: string; name: string; permissions: string[] };

export type NewGrant = {
  roleId: string;
  personId: string | null;
  groupId: string | null;
  itemId: string | null;
};

export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

function xsrfToken(): string {
  const entry = document.cookie
    .split('; ')
    .find((cookie) => cookie.startsWith('XSRF-TOKEN='));
  return entry ? decodeURIComponent(entry.slice('XSRF-TOKEN='.length)) : '';
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (method !== 'GET') {
    headers['X-XSRF-TOKEN'] = xsrfToken();
  }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  const response = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (response.status === 204) {
    return undefined as T;
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    const message: string =
      data?.detail ?? data?.title ?? `Request failed (${response.status})`;
    throw new ApiError(response.status, message);
  }
  return data as T;
}

/** Returns the signed-in person, or null when nobody is signed in. */
export async function getMe(): Promise<Me | null> {
  try {
    return await request<Me>('GET', '/api/me');
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return null;
    }
    throw error;
  }
}

export function signIn(email: string, password: string): Promise<Me> {
  return request<Me>('POST', '/api/session', { email, password });
}

export function signOut(): Promise<void> {
  return request<void>('DELETE', '/api/session');
}

/** Grants at one item, or organisation-wide when itemId is null. */
export function listGrants(itemId: string | null): Promise<Grant[]> {
  const query = itemId === null ? '' : `?itemId=${encodeURIComponent(itemId)}`;
  return request<Grant[]>('GET', `/api/grants${query}`);
}

export function createGrant(grant: NewGrant): Promise<{ id: string }> {
  return request<{ id: string }>('POST', '/api/grants', grant);
}

export function deleteGrant(id: string): Promise<void> {
  return request<void>('DELETE', `/api/grants/${encodeURIComponent(id)}`);
}

export function listPeople(): Promise<Person[]> {
  return request<Person[]>('GET', '/api/people');
}

export function listGroups(): Promise<Group[]> {
  return request<Group[]>('GET', '/api/groups');
}

export function listRoles(): Promise<Role[]> {
  return request<Role[]>('GET', '/api/roles');
}
