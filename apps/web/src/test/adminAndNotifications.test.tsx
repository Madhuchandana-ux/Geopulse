import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { adminApi } from '../api/admin';
import { notificationsApi } from '../api/notifications';
import { NotificationBell } from '../components/NotificationBell';
import { AdminDashboardPage } from '../pages/AdminDashboardPage';

function renderWithQuery(ui: React.ReactNode) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>);
}

describe('Admin Console & Notification Bell', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('admin can view KPIs and verify a pending provider', async () => {
    vi.spyOn(adminApi, 'getOverview').mockResolvedValue({
      totalUsers: 8,
      customerCount: 5,
      providerCount: 2,
      adminCount: 1,
      pendingProviders: 1,
      verifiedProviders: 1,
      onlineVerifiedProviders: 1,
      totalBookings: 4,
      bookingsByStatus: { COMPLETED: 3, CANCELLED: 1 },
      completionRatePercent: 75,
      cancellationRatePercent: 25,
      pendingOutboxEvents: 0,
      failedOutboxEvents: 0,
    });

    vi.spyOn(adminApi, 'listProviders').mockResolvedValue({
      items: [
        {
          id: 'prov-pending',
          userId: 'u-prov',
          displayName: 'SparkPro Electric',
          bio: 'Certified technician',
          verificationStatus: 'PENDING',
          availabilityStatus: 'OFFLINE',
          serviceRadiusKm: 10,
          activeLatitude: null,
          activeLongitude: null,
          activeGeohash: null,
          locationUpdatedAt: null,
          ratingAvg: 0,
          ratingCount: 0,
          services: [
            {
              id: 'svc-1',
              categoryId: 'cat-1',
              categoryName: 'Electrical',
              baseRate: 50,
              currency: 'USD',
              active: true,
            },
          ],
          createdAt: '2026-12-07T06:00:00Z',
        },
      ],
      page: 0,
      size: 30,
      totalElements: 1,
      totalPages: 1,
    });

    const verifySpy = vi.spyOn(adminApi, 'updateProviderVerification').mockResolvedValue({
      id: 'prov-pending',
      userId: 'u-prov',
      displayName: 'SparkPro Electric',
      bio: 'Certified technician',
      verificationStatus: 'VERIFIED',
      availabilityStatus: 'OFFLINE',
      serviceRadiusKm: 10,
      activeLatitude: null,
      activeLongitude: null,
      activeGeohash: null,
      locationUpdatedAt: null,
      ratingAvg: 0,
      ratingCount: 0,
      services: [],
      createdAt: '2026-12-07T06:00:00Z',
    });

    const user = userEvent.setup();
    renderWithQuery(<AdminDashboardPage />);

    await waitFor(() => expect(screen.getByText('SparkPro Electric')).toBeInTheDocument());
    expect(screen.getByText(/75% completed/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^verify$/i }));
    await waitFor(() =>
      expect(verifySpy).toHaveBeenCalledWith('prov-pending', 'VERIFIED', undefined)
    );
  });

  it('notification bell shows unread badge and marks notifications read', async () => {
    vi.spyOn(notificationsApi, 'unreadCount').mockResolvedValue({ unreadCount: 1 });
    vi.spyOn(notificationsApi, 'list').mockResolvedValue({
      items: [
        {
          id: 'notif-1',
          bookingId: 'bk-1',
          type: 'BOOKING_ACCEPTED',
          title: 'Booking Accepted',
          body: 'Your provider accepted booking GP-20261207-ABC123.',
          read: false,
          readAt: null,
          createdAt: '2026-12-07T07:00:00Z',
        },
      ],
      page: 0,
      size: 12,
      totalElements: 1,
      totalPages: 1,
    });
    const markReadSpy = vi.spyOn(notificationsApi, 'markAsRead').mockResolvedValue({
      id: 'notif-1',
      bookingId: 'bk-1',
      type: 'BOOKING_ACCEPTED',
      title: 'Booking Accepted',
      body: 'Your provider accepted booking GP-20261207-ABC123.',
      read: true,
      readAt: '2026-12-07T07:05:00Z',
      createdAt: '2026-12-07T07:00:00Z',
    });

    const user = userEvent.setup();
    renderWithQuery(<NotificationBell />);

    await waitFor(() => expect(screen.getByText('1')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /notifications/i }));

    await waitFor(() => expect(screen.getByText('Booking Accepted')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: /mark read/i }));
    await waitFor(() => expect(markReadSpy).toHaveBeenCalledWith('notif-1'));
  });
});
