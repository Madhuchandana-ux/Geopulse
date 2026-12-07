import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, apiRequest, getAccessToken, setAccessToken } from '../api/client';

describe('API client token refresh and ProblemDetail parsing', () => {
  afterEach(() => {
    setAccessToken(null);
    vi.restoreAllMocks();
  });

  it('refreshes access token once on 401 and retries original request', async () => {
    setAccessToken('expired-token');

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: 401, errorCode: 'UNAUTHORIZED', detail: 'Expired' }), {
          status: 401,
          headers: { 'Content-Type': 'application/problem+json' },
        })
      )
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: 'fresh-token',
            expiresInSeconds: 900,
            user: { id: 'u1', email: 'asha@example.com', fullName: 'Asha', phoneNumber: null, role: 'CUSTOMER', status: 'ACTIVE', createdAt: '2026-12-07T00:00:00Z' },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify([{ id: 'c1', name: 'Electrical' }]), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      );

    vi.stubGlobal('fetch', fetchMock);

    const categories = await apiRequest<Array<{ id: string; name: string }>>('/categories');
    expect(categories).toEqual([{ id: 'c1', name: 'Electrical' }]);
    expect(getAccessToken()).toBe('fresh-token');
    expect(fetchMock).toHaveBeenCalledTimes(3);

    const retryHeaders = fetchMock.mock.calls[2][1]?.headers as Headers;
    expect(retryHeaders.get('Authorization')).toBe('Bearer fresh-token');
  });

  it('throws ApiError with RFC 7807 errorCode and violations', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          status: 400,
          title: 'Validation Failed',
          detail: 'One or more request fields failed validation.',
          errorCode: 'VALIDATION_FAILED',
          violations: [{ field: 'email', message: 'must be a well-formed email address' }],
        }),
        { status: 400, headers: { 'Content-Type': 'application/problem+json' } }
      )
    );
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiRequest('/auth/register', { method: 'POST', body: {}, skipAuthRefresh: true })).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      errorCode: 'VALIDATION_FAILED',
      violations: [{ field: 'email', message: 'must be a well-formed email address' }],
    } satisfies Partial<ApiError>);
  });
});
