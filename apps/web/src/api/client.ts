import type { AuthResponse, ProblemDetail, ViolationItem } from '../types/api';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/api/v1').replace(/\/$/, '');

export class ApiError extends Error {
  readonly status: number;
  readonly errorCode: string;
  readonly violations: ViolationItem[];

  constructor(problem: ProblemDetail, fallbackMessage: string) {
    super(problem.detail || problem.title || fallbackMessage);
    this.name = 'ApiError';
    this.status = problem.status;
    this.errorCode = problem.errorCode || 'API_ERROR';
    this.violations = problem.violations || [];
  }
}

let inMemoryAccessToken: string | null = null;
let refreshPromise: Promise<AuthResponse | null> | null = null;
let onSessionInvalidated: (() => void) | null = null;

export function getAccessToken(): string | null {
  return inMemoryAccessToken;
}

export function setAccessToken(token: string | null): void {
  inMemoryAccessToken = token;
}

export function setSessionInvalidatedHandler(handler: (() => void) | null): void {
  onSessionInvalidated = handler;
}

export async function refreshAccessToken(): Promise<AuthResponse | null> {
  if (refreshPromise) {
    return refreshPromise;
  }

  refreshPromise = (async () => {
    try {
      const response = await fetch(`${API_BASE_URL}/auth/refresh`, {
        method: 'POST',
        credentials: 'include',
      });

      if (!response.ok) {
        inMemoryAccessToken = null;
        return null;
      }

      const data = (await response.json()) as AuthResponse;
      inMemoryAccessToken = data.accessToken;
      return data;
    } catch {
      inMemoryAccessToken = null;
      return null;
    } finally {
      refreshPromise = null;
    }
  })();

  return refreshPromise;
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown;
  skipAuthRefresh?: boolean;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { body, headers: customHeaders, skipAuthRefresh = false, ...rest } = options;

  const execute = async (token: string | null): Promise<Response> => {
    const headers = new Headers(customHeaders);
    if (body !== undefined && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    if (token) {
      headers.set('Authorization', `Bearer ${token}`);
    }

    return fetch(`${API_BASE_URL}${path}`, {
      ...rest,
      headers,
      credentials: 'include',
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  };

  let response = await execute(inMemoryAccessToken);

  const isAuthEndpoint =
    path.startsWith('/auth/login') ||
    path.startsWith('/auth/register') ||
    path.startsWith('/auth/refresh');

  if (response.status === 401 && !skipAuthRefresh && !isAuthEndpoint) {
    const refreshed = await refreshAccessToken();
    if (refreshed?.accessToken) {
      response = await execute(refreshed.accessToken);
    } else {
      onSessionInvalidated?.();
    }
  }

  if (!response.ok) {
    let problem: ProblemDetail = { status: response.status };
    try {
      problem = (await response.json()) as ProblemDetail;
    } catch {
      // Non-JSON error body
    }
    throw new ApiError(problem, `Request failed with status ${response.status}`);
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}
