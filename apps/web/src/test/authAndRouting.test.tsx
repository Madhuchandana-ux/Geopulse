import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../auth/AuthContext';
import { ProtectedRoute } from '../components/ProtectedRoute';
import { LoginPage } from '../pages/LoginPage';
import { RegisterPage } from '../pages/RegisterPage';
import { setAccessToken } from '../api/client';

function renderWithRouter(initialEntries: string[], ui: React.ReactNode) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <MemoryRouter initialEntries={initialEntries}>{ui}</MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>
  );
}

describe('Authentication & Role-Based Routing', () => {
  afterEach(() => {
    setAccessToken(null);
    vi.restoreAllMocks();
  });

  it('redirects unauthenticated users to /login', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(null, { status: 401 }))
    );

    renderWithRouter(
      ['/customer'],
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route
          path="/customer"
          element={
            <ProtectedRoute allowedRoles={['CUSTOMER']}>
              <div>Customer Secret</div>
            </ProtectedRoute>
          }
        />
      </Routes>
    );

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /sign in to geopulse/i })).toBeInTheDocument();
    });
  });

  it('validates login form and signs in a customer', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 })) // initial refresh
      .mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: 'jwt-customer',
            expiresInSeconds: 900,
            user: {
              id: 'c1',
              email: 'asha@example.com',
              fullName: 'Asha Verma',
              phoneNumber: null,
              role: 'CUSTOMER',
              status: 'ACTIVE',
              createdAt: '2026-12-07T00:00:00Z',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      );
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderWithRouter(
      ['/login'],
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/customer" element={<div>Customer Home</div>} />
      </Routes>
    );

    await waitFor(() => expect(screen.getByRole('button', { name: /sign in/i })).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /sign in/i }));
    expect(screen.getByRole('alert')).toHaveTextContent(/valid email/i);

    await user.type(screen.getByLabelText(/email address/i), 'asha@example.com');
    await user.type(screen.getByLabelText(/password/i), 'StrongPass!123');
    await user.click(screen.getByRole('button', { name: /sign in/i }));

    await waitFor(() => expect(screen.getByText('Customer Home')).toBeInTheDocument());
  });

  it('prevents CUSTOMER from accessing /provider route', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            accessToken: 'jwt-customer',
            expiresInSeconds: 900,
            user: {
              id: 'c1',
              email: 'asha@example.com',
              fullName: 'Asha Verma',
              phoneNumber: null,
              role: 'CUSTOMER',
              status: 'ACTIVE',
              createdAt: '2026-12-07T00:00:00Z',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        )
      )
    );

    renderWithRouter(
      ['/provider'],
      <Routes>
        <Route
          path="/provider"
          element={
            <ProtectedRoute allowedRoles={['PROVIDER']}>
              <div>Provider Console</div>
            </ProtectedRoute>
          }
        />
        <Route path="/customer" element={<div>Redirected Customer Dashboard</div>} />
      </Routes>
    );

    await waitFor(() => expect(screen.getByText('Redirected Customer Dashboard')).toBeInTheDocument());
  });

  it('validates E.164 phone number on registration', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(null, { status: 401 })));
    const user = userEvent.setup();

    renderWithRouter(
      ['/register'],
      <Routes>
        <Route path="/register" element={<RegisterPage />} />
      </Routes>
    );

    await user.type(screen.getByLabelText(/full name/i), 'Ravi Kumar');
    await user.type(screen.getByLabelText(/email address/i), 'ravi@example.com');
    await user.type(screen.getByLabelText(/phone number/i), 'invalid-phone');
    await user.type(screen.getByLabelText(/password/i), 'StrongPass!123');
    await user.click(screen.getByRole('button', { name: /create account/i }));

    expect(screen.getByRole('alert')).toHaveTextContent(/E\.164/i);
  });
});
