import { apiRequest } from './client';
import type {
  AdminAnalyticsOverview,
  AdminAuditLogItem,
  AvailabilityStatus,
  BookingResponse,
  BookingStatus,
  CreateServiceCategoryRequest,
  OutboxEventItem,
  PageResponse,
  ProviderProfile,
  ServiceCategory,
  UpdateServiceCategoryRequest,
  UserRole,
  UserStatus,
  UserSummary,
  VerificationStatus,
} from '../types/api';

export const adminApi = {
  getOverview(): Promise<AdminAnalyticsOverview> {
    return apiRequest<AdminAnalyticsOverview>('/admin/analytics/overview');
  },

  listUsers(
    params: { role?: UserRole; status?: UserStatus; page?: number; size?: number } = {}
  ): Promise<PageResponse<UserSummary>> {
    const query = new URLSearchParams();
    if (params.role) {
      query.set('role', params.role);
    }
    if (params.status) {
      query.set('status', params.status);
    }
    query.set('page', String(params.page ?? 0));
    query.set('size', String(params.size ?? 20));
    return apiRequest<PageResponse<UserSummary>>(`/admin/users?${query.toString()}`);
  },

  updateUserStatus(userId: string, status: UserStatus): Promise<UserSummary> {
    return apiRequest<UserSummary>(`/admin/users/${userId}/status`, {
      method: 'PATCH',
      body: { status },
    });
  },

  listProviders(
    params: {
      verificationStatus?: VerificationStatus;
      availabilityStatus?: AvailabilityStatus;
      page?: number;
      size?: number;
    } = {}
  ): Promise<PageResponse<ProviderProfile>> {
    const query = new URLSearchParams();
    if (params.verificationStatus) {
      query.set('verificationStatus', params.verificationStatus);
    }
    if (params.availabilityStatus) {
      query.set('availabilityStatus', params.availabilityStatus);
    }
    query.set('page', String(params.page ?? 0));
    query.set('size', String(params.size ?? 20));
    return apiRequest<PageResponse<ProviderProfile>>(`/admin/providers?${query.toString()}`);
  },

  updateProviderVerification(
    providerId: string,
    status: VerificationStatus,
    reason?: string
  ): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>(`/admin/providers/${providerId}/verification`, {
      method: 'PATCH',
      body: reason ? { status, reason } : { status },
    });
  },

  listCategories(): Promise<ServiceCategory[]> {
    return apiRequest<ServiceCategory[]>('/admin/categories');
  },

  createCategory(payload: CreateServiceCategoryRequest): Promise<ServiceCategory> {
    return apiRequest<ServiceCategory>('/admin/categories', {
      method: 'POST',
      body: payload,
    });
  },

  updateCategory(categoryId: string, payload: UpdateServiceCategoryRequest): Promise<ServiceCategory> {
    return apiRequest<ServiceCategory>(`/admin/categories/${categoryId}`, {
      method: 'PATCH',
      body: payload,
    });
  },

  listBookings(
    params: { status?: BookingStatus; page?: number; size?: number } = {}
  ): Promise<PageResponse<BookingResponse>> {
    const query = new URLSearchParams();
    if (params.status) {
      query.set('status', params.status);
    }
    query.set('page', String(params.page ?? 0));
    query.set('size', String(params.size ?? 20));
    return apiRequest<PageResponse<BookingResponse>>(`/admin/bookings?${query.toString()}`);
  },

  listAuditLogs(page = 0, size = 20): Promise<PageResponse<AdminAuditLogItem>> {
    return apiRequest<PageResponse<AdminAuditLogItem>>(`/admin/audit-logs?page=${page}&size=${size}`);
  },

  listFailedOutbox(page = 0, size = 20): Promise<PageResponse<OutboxEventItem>> {
    return apiRequest<PageResponse<OutboxEventItem>>(`/admin/outbox/failed?page=${page}&size=${size}`);
  },

  retryOutboxEvent(eventId: string): Promise<OutboxEventItem> {
    return apiRequest<OutboxEventItem>(`/admin/outbox/${eventId}/retry`, {
      method: 'POST',
    });
  },
};
