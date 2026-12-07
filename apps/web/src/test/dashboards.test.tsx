import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { bookingsApi } from '../api/bookings';
import { providersApi } from '../api/providers';
import { CustomerDashboardPage } from '../pages/CustomerDashboardPage';
import { ProviderDashboardPage } from '../pages/ProviderDashboardPage';
import type { BookingResponse, ProviderProfile, ServiceCategory } from '../types/api';

function renderWithQuery(ui: React.ReactNode) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>);
}

const sampleCategory: ServiceCategory = {
  id: 'cat-1',
  slug: 'electrical',
  name: 'Electrical',
  description: 'Electrical repairs',
  basePriceHint: 350,
  currency: 'INR',
  active: true,
};

const sampleBooking: BookingResponse = {
  id: 'bk-1',
  referenceCode: 'GP-20261207-ABC123',
  customerId: 'cust-1',
  providerId: 'prov-1',
  providerDisplayName: 'QuickFix Electricals',
  categoryId: 'cat-1',
  categoryName: 'Electrical',
  status: 'REQUESTED',
  serviceAddress: '12 MG Road, Bengaluru',
  serviceLatitude: 12.9716,
  serviceLongitude: 77.5946,
  serviceGeohash: 'tdr1y9t',
  customerNotes: 'Breaker tripping',
  quotedAmount: 350,
  currency: 'INR',
  scheduledAt: null,
  acceptedAt: null,
  startedAt: null,
  completedAt: null,
  cancelledAt: null,
  cancelledBy: null,
  cancellationReason: null,
  version: 0,
  createdAt: '2026-12-07T06:00:00Z',
  updatedAt: '2026-12-07T06:00:00Z',
};

describe('Customer & Provider Dashboards', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('customer can search nearby providers and create a booking with Idempotency-Key', async () => {
    vi.spyOn(providersApi, 'listCategories').mockResolvedValue([sampleCategory]);
    vi.spyOn(providersApi, 'findNearby').mockResolvedValue({
      searchCenter: { lat: 12.9716, lng: 77.5946, geohash: 'tdr1y' },
      radiusKm: 5,
      providers: [
        {
          providerId: 'prov-1',
          displayName: 'QuickFix Electricals',
          bio: 'Licensed electrician',
          ratingAvg: 4.85,
          ratingCount: 42,
          distanceKm: 1.25,
          latitude: 12.972,
          longitude: 77.595,
          availabilityStatus: 'ONLINE',
          service: { categoryId: 'cat-1', categoryName: 'Electrical', baseRate: 350, currency: 'INR' },
          lastLocationUpdatedAt: '2026-12-07T06:00:00Z',
        },
      ],
    });
    vi.spyOn(bookingsApi, 'list').mockResolvedValue({
      items: [sampleBooking],
      page: 0,
      size: 25,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(bookingsApi, 'getHistory').mockResolvedValue([]);
    const createSpy = vi.spyOn(bookingsApi, 'create').mockResolvedValue(sampleBooking);

    const user = userEvent.setup();
    renderWithQuery(<CustomerDashboardPage />);

    await waitFor(() => expect(screen.getByRole('option', { name: 'Electrical' })).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /^search$/i }));
    await waitFor(() => expect(screen.getByText('QuickFix Electricals')).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /book provider/i }));
    await user.type(screen.getByLabelText(/service address/i), '12 MG Road, Bengaluru');
    await user.click(screen.getByRole('button', { name: /confirm booking/i }));

    await waitFor(() => expect(createSpy).toHaveBeenCalledTimes(1));
    expect(createSpy.mock.calls[0][0]).toMatchObject({
      providerId: 'prov-1',
      categoryId: 'cat-1',
      serviceAddress: '12 MG Road, Bengaluru',
    });
    expect(createSpy.mock.calls[0][1]).toBeTruthy();
  });

  it('provider can accept incoming requests and send GPS ping', async () => {
    const sampleProfile: ProviderProfile = {
      id: 'prov-1',
      userId: 'u-prov',
      displayName: 'QuickFix Electricals',
      bio: 'Licensed electrician',
      verificationStatus: 'VERIFIED',
      availabilityStatus: 'ONLINE',
      serviceRadiusKm: 10,
      activeLatitude: 12.9716,
      activeLongitude: 77.5946,
      activeGeohash: 'tdr1y9t',
      locationUpdatedAt: '2026-12-07T06:00:00Z',
      ratingAvg: 4.85,
      ratingCount: 42,
      services: [
        { id: 'svc-1', categoryId: 'cat-1', categoryName: 'Electrical', baseRate: 350, currency: 'INR', active: true },
      ],
      createdAt: '2026-12-07T05:00:00Z',
    };

    vi.spyOn(providersApi, 'listCategories').mockResolvedValue([sampleCategory]);
    vi.spyOn(providersApi, 'getMyProfile').mockResolvedValue(sampleProfile);
    vi.spyOn(bookingsApi, 'listIncoming').mockResolvedValue({
      items: [sampleBooking],
      page: 0,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    vi.spyOn(bookingsApi, 'list').mockResolvedValue({
      items: [sampleBooking],
      page: 0,
      size: 25,
      totalElements: 1,
      totalPages: 1,
    });
    const acceptSpy = vi.spyOn(bookingsApi, 'accept').mockResolvedValue({
      ...sampleBooking,
      status: 'ACCEPTED',
    });
    const locationSpy = vi.spyOn(providersApi, 'updateLocation').mockResolvedValue({
      providerId: 'prov-1',
      latitude: 12.9716,
      longitude: 77.5946,
      geohash: 'tdr1y9t',
      recordedAt: '2026-12-07T06:05:00Z',
      checkpointPersisted: true,
      broadcastBookingIds: ['bk-1'],
    });

    const user = userEvent.setup();
    renderWithQuery(<ProviderDashboardPage />);

    await waitFor(() => expect(screen.getByRole('button', { name: /accept/i })).toBeInTheDocument());

    await user.click(screen.getByRole('button', { name: /accept/i }));
    await waitFor(() => expect(acceptSpy).toHaveBeenCalledWith('bk-1'));

    await user.click(screen.getByRole('button', { name: /send ping/i }));
    await waitFor(() => expect(locationSpy).toHaveBeenCalledTimes(1));
    expect(locationSpy).toHaveBeenCalledWith({
      latitude: 12.9716,
      longitude: 77.5946,
      accuracy: 10,
    });
    expect(screen.getByText(/tdr1y9t/i)).toBeInTheDocument();
  });
});
