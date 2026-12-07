import { apiRequest } from './client';
import type {
  BookingResponse,
  BookingStatus,
  BookingStatusHistoryItem,
  CreateBookingRequest,
  PageResponse,
} from '../types/api';

export const bookingsApi = {
  create(payload: CreateBookingRequest, idempotencyKey: string): Promise<BookingResponse> {
    return apiRequest<BookingResponse>('/bookings', {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
      },
      body: payload,
    });
  },

  list(params: { status?: BookingStatus; page?: number; size?: number } = {}): Promise<PageResponse<BookingResponse>> {
    const query = new URLSearchParams();
    if (params.status) {
      query.set('status', params.status);
    }
    query.set('page', String(params.page ?? 0));
    query.set('size', String(params.size ?? 20));
    return apiRequest<PageResponse<BookingResponse>>(`/bookings?${query.toString()}`);
  },

  listIncoming(page = 0, size = 20): Promise<PageResponse<BookingResponse>> {
    return apiRequest<PageResponse<BookingResponse>>(`/bookings/incoming?page=${page}&size=${size}`);
  },

  getById(bookingId: string): Promise<BookingResponse> {
    return apiRequest<BookingResponse>(`/bookings/${bookingId}`);
  },

  getHistory(bookingId: string): Promise<BookingStatusHistoryItem[]> {
    return apiRequest<BookingStatusHistoryItem[]>(`/bookings/${bookingId}/history`);
  },

  accept(bookingId: string): Promise<BookingResponse> {
    return apiRequest<BookingResponse>(`/bookings/${bookingId}/accept`, {
      method: 'POST',
    });
  },

  reject(bookingId: string, reason?: string): Promise<BookingResponse> {
    return apiRequest<BookingResponse>(`/bookings/${bookingId}/reject`, {
      method: 'POST',
      body: reason ? { reason } : {},
    });
  },

  cancel(bookingId: string, reason?: string): Promise<BookingResponse> {
    return apiRequest<BookingResponse>(`/bookings/${bookingId}/cancel`, {
      method: 'POST',
      body: reason ? { reason } : {},
    });
  },

  updateStatus(
    bookingId: string,
    status: 'PROVIDER_EN_ROUTE' | 'IN_PROGRESS' | 'COMPLETED',
    reason?: string
  ): Promise<BookingResponse> {
    return apiRequest<BookingResponse>(`/bookings/${bookingId}/status`, {
      method: 'PATCH',
      body: reason ? { status, reason } : { status },
    });
  },
};
