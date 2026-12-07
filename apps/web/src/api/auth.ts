import { apiRequest } from './client';
import type { AuthResponse, LoginRequest, RegisterRequest, UserSummary } from '../types/api';

export const authApi = {
  register(payload: RegisterRequest): Promise<AuthResponse> {
    return apiRequest<AuthResponse>('/auth/register', {
      method: 'POST',
      body: payload,
      skipAuthRefresh: true,
    });
  },

  login(payload: LoginRequest): Promise<AuthResponse> {
    return apiRequest<AuthResponse>('/auth/login', {
      method: 'POST',
      body: payload,
      skipAuthRefresh: true,
    });
  },

  me(): Promise<UserSummary> {
    return apiRequest<UserSummary>('/auth/me');
  },

  logout(): Promise<void> {
    return apiRequest<void>('/auth/logout', {
      method: 'POST',
      skipAuthRefresh: true,
    });
  },
};
