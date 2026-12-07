import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { authApi } from '../api/auth';
import {
  refreshAccessToken,
  setAccessToken,
  setSessionInvalidatedHandler,
} from '../api/client';
import type { AuthResponse, LoginRequest, RegisterRequest, UserSummary } from '../types/api';

interface AuthContextValue {
  user: UserSummary | null;
  isInitializing: boolean;
  login: (payload: LoginRequest) => Promise<UserSummary>;
  register: (payload: RegisterRequest) => Promise<UserSummary>;
  logout: () => Promise<void>;
  refreshSession: () => Promise<boolean>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<UserSummary | null>(null);
  const [isInitializing, setIsInitializing] = useState(true);

  const applyAuthResponse = useCallback((auth: AuthResponse): UserSummary => {
    setAccessToken(auth.accessToken);
    setUser(auth.user);
    return auth.user;
  }, []);

  const refreshSession = useCallback(async (): Promise<boolean> => {
    const refreshed = await refreshAccessToken();
    if (!refreshed) {
      setAccessToken(null);
      setUser(null);
      return false;
    }
    setAccessToken(refreshed.accessToken);
    setUser(refreshed.user);
    return true;
  }, []);

  useEffect(() => {
    setSessionInvalidatedHandler(() => {
      setAccessToken(null);
      setUser(null);
    });

    let active = true;
    (async () => {
      const refreshed = await refreshAccessToken();
      if (active) {
        if (refreshed) {
          setAccessToken(refreshed.accessToken);
          setUser(refreshed.user);
        }
        setIsInitializing(false);
      }
    })();

    return () => {
      active = false;
      setSessionInvalidatedHandler(null);
    };
  }, []);

  const login = useCallback(
    async (payload: LoginRequest) => {
      const auth = await authApi.login(payload);
      return applyAuthResponse(auth);
    },
    [applyAuthResponse]
  );

  const register = useCallback(
    async (payload: RegisterRequest) => {
      const auth = await authApi.register(payload);
      return applyAuthResponse(auth);
    },
    [applyAuthResponse]
  );

  const logout = useCallback(async () => {
    try {
      await authApi.logout();
    } finally {
      setAccessToken(null);
      setUser(null);
    }
  }, []);

  return (
    <AuthContext.Provider
      value={{
        user,
        isInitializing,
        login,
        register,
        logout,
        refreshSession,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return ctx;
}
