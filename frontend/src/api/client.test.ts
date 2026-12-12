import { createApiClient } from './client';

describe('createApiClient', () => {
  it('sends the bearer token to the gateway path', async () => {
    const fetchMock = vi.fn(async (req: Request) => {
      void req;
      return new Response('{}', { headers: { 'content-type': 'application/json' } });
    });
    const client = createApiClient<Record<string, never>>(() => 'tok');
    const c2 = createApiClient<Record<string, never>>(() => 'tok', 'http://gw/api/v1');
    void client;
    // Request type is unconstrained here because no service paths are generated yet.
    await (c2 as unknown as { GET: (p: string, o: object) => Promise<unknown> }).GET('/ping', {
      fetch: fetchMock,
    });
    const req = fetchMock.mock.calls[0]?.[0] as Request;
    expect(req.url).toBe('http://gw/api/v1/ping');
    expect(req.headers.get('Authorization')).toBe('Bearer tok');
  });

  it('omits the header without a token', async () => {
    const fetchMock = vi.fn(async (req: Request) => {
      void req;
      return new Response('{}', { headers: { 'content-type': 'application/json' } });
    });
    const c = createApiClient<Record<string, never>>(() => undefined, 'http://gw/api/v1');
    await (c as unknown as { GET: (p: string, o: object) => Promise<unknown> }).GET('/ping', {
      fetch: fetchMock,
    });
    expect((fetchMock.mock.calls[0]?.[0] as Request).headers.has('Authorization')).toBe(false);
  });
});
