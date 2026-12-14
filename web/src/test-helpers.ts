import { vi } from 'vitest';

export type ApiFailure = { status: number; detail: string };
export type Route = unknown;
export type Call = { method: string; path: string; body: unknown };

function isFailure(value: unknown): value is ApiFailure {
  return typeof value === 'object' && value !== null && 'status' in value && 'detail' in value;
}

/**
 * Replaces global fetch. Keys are "METHOD /path" (query string ignored).
 * A value is the JSON body for a 200 response, `null` for a 204 response, or
 * { status, detail } for a ProblemDetail error, or a Response used as-is. An unmocked GET answers [];
 * an unmocked write throws so the test fails loudly.
 */
export function mockApi(routes: Record<string, Route>) {
  const calls: Call[] = [];
  const fetchMock = vi.fn(async (input: string | URL, init?: RequestInit) => {
    const url = new URL(String(input), 'http://localhost');
    const method = (init?.method ?? 'GET').toUpperCase();
    const key = `${method} ${url.pathname}`;
    const body = typeof init?.body === 'string' ? JSON.parse(init.body) : undefined;
    calls.push({ method, path: url.pathname + url.search, body });

    if (!(key in routes)) {
      if (method === 'GET') return json(200, []);
      throw new Error(`Unmocked request: ${key}`);
    }
    const route = routes[key];
    if (route instanceof Response) return route;
    if (isFailure(route)) {
      return json(route.status, {
        type: 'about:blank',
        title: 'Error',
        status: route.status,
        detail: route.detail,
      });
    }
    if (route === null) return new Response(null, { status: 204 });
    return json(200, route);
  });
  vi.stubGlobal('fetch', fetchMock);
  return { calls, fetchMock };
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}
