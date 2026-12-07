export type UserRole = 'CUSTOMER' | 'PROVIDER' | 'ADMIN';
export type UserStatus = 'ACTIVE' | 'SUSPENDED' | 'DEACTIVATED';
export type VerificationStatus = 'PENDING' | 'VERIFIED' | 'REJECTED' | 'SUSPENDED';
export type AvailabilityStatus = 'OFFLINE' | 'ONLINE' | 'BUSY';

export type BookingStatus =
  | 'REQUESTED'
  | 'ACCEPTED'
  | 'REJECTED'
  | 'PROVIDER_EN_ROUTE'
  | 'IN_PROGRESS'
  | 'COMPLETED'
  | 'CANCELLED'
  | 'EXPIRED';

export const TRACKABLE_BOOKING_STATUSES: ReadonlySet<BookingStatus> = new Set([
  'ACCEPTED',
  'PROVIDER_EN_ROUTE',
  'IN_PROGRESS',
]);

export const TERMINAL_BOOKING_STATUSES: ReadonlySet<BookingStatus> = new Set([
  'REJECTED',
  'COMPLETED',
  'CANCELLED',
  'EXPIRED',
]);

export interface ViolationItem {
  field: string;
  message: string;
}

export interface ProblemDetail {
  type?: string;
  title?: string;
  status: number;
  detail?: string;
  instance?: string;
  errorCode?: string;
  traceId?: string;
  timestamp?: string;
  violations?: ViolationItem[];
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface UserSummary {
  id: string;
  email: string;
  fullName: string;
  phoneNumber: string | null;
  role: UserRole;
  status: UserStatus;
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  expiresInSeconds: number;
  user: UserSummary;
}

export interface RegisterRequest {
  email: string;
  password: string;
  fullName: string;
  phoneNumber?: string;
  role: 'CUSTOMER' | 'PROVIDER';
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface ServiceCategory {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  basePriceHint: number | null;
  currency: string;
  active: boolean;
}

export interface ProviderServiceItem {
  id: string;
  categoryId: string;
  categoryName: string;
  baseRate: number;
  currency: string;
  active: boolean;
}

export interface ProviderProfile {
  id: string;
  userId: string;
  displayName: string;
  bio: string | null;
  verificationStatus: VerificationStatus;
  availabilityStatus: AvailabilityStatus;
  serviceRadiusKm: number;
  activeLatitude: number | null;
  activeLongitude: number | null;
  activeGeohash: string | null;
  locationUpdatedAt: string | null;
  ratingAvg: number;
  ratingCount: number;
  services: ProviderServiceItem[];
  createdAt: string;
}

export interface ProviderServiceOfferInput {
  categoryId: string;
  baseRate: number;
  currency: string;
}

export interface UpsertProviderProfileRequest {
  displayName: string;
  bio?: string;
  serviceRadiusKm: number;
  services: ProviderServiceOfferInput[];
}

export interface UpdateAvailabilityRequest {
  availabilityStatus: AvailabilityStatus;
  latitude?: number;
  longitude?: number;
}

export interface NearbyProvider {
  providerId: string;
  displayName: string;
  bio: string | null;
  ratingAvg: number;
  ratingCount: number;
  distanceKm: number;
  latitude: number;
  longitude: number;
  availabilityStatus: AvailabilityStatus;
  service: {
    categoryId: string;
    categoryName: string;
    baseRate: number;
    currency: string;
  };
  lastLocationUpdatedAt: string;
}

export interface NearbySearchResponse {
  searchCenter: {
    lat: number;
    lng: number;
    geohash: string;
  };
  radiusKm: number;
  providers: NearbyProvider[];
}

export interface UpdateLocationRequest {
  latitude: number;
  longitude: number;
  accuracy?: number;
  heading?: number;
  speedKmh?: number;
  recordedAt?: string;
  bookingId?: string;
}

export interface LocationUpdateResponse {
  providerId: string;
  latitude: number;
  longitude: number;
  geohash: string;
  recordedAt: string;
  checkpointPersisted: boolean;
  broadcastBookingIds: string[];
}

export interface TrackingLocationEvent {
  bookingId: string;
  providerId: string;
  latitude: number;
  longitude: number;
  accuracy: number | null;
  heading: number | null;
  speedKmh: number | null;
  recordedAt: string;
}

export interface CreateBookingRequest {
  providerId: string;
  categoryId: string;
  serviceAddress: string;
  serviceLatitude: number;
  serviceLongitude: number;
  customerNotes?: string;
  scheduledAt?: string | null;
}

export interface BookingResponse {
  id: string;
  referenceCode: string;
  customerId: string;
  providerId: string;
  providerDisplayName: string;
  categoryId: string;
  categoryName: string;
  status: BookingStatus;
  serviceAddress: string;
  serviceLatitude: number;
  serviceLongitude: number;
  serviceGeohash: string;
  customerNotes: string | null;
  quotedAmount: number;
  currency: string;
  scheduledAt: string | null;
  acceptedAt: string | null;
  startedAt: string | null;
  completedAt: string | null;
  cancelledAt: string | null;
  cancelledBy: string | null;
  cancellationReason: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface BookingStatusHistoryItem {
  id: string;
  bookingId: string;
  fromStatus: BookingStatus | null;
  toStatus: BookingStatus;
  changedByUserId: string | null;
  reason: string | null;
  createdAt: string;
}

export interface NotificationItem {
  id: string;
  bookingId: string | null;
  type: string;
  title: string;
  body: string;
  read: boolean;
  readAt: string | null;
  createdAt: string;
}

export interface AdminAnalyticsOverview {
  totalUsers: number;
  customerCount: number;
  providerCount: number;
  adminCount: number;
  pendingProviders: number;
  verifiedProviders: number;
  onlineVerifiedProviders: number;
  totalBookings: number;
  bookingsByStatus: Record<string, number>;
  completionRatePercent: number;
  cancellationRatePercent: number;
  pendingOutboxEvents: number;
  failedOutboxEvents: number;
}

export interface AdminAuditLogItem {
  id: string;
  actorUserId: string;
  action: string;
  targetType: string;
  targetId: string;
  details: string | null;
  traceId: string | null;
  createdAt: string;
}

export interface OutboxEventItem {
  id: string;
  aggregateType: string;
  aggregateId: string;
  eventType: string;
  topic: string;
  partitionKey: string;
  status: 'PENDING' | 'RETRY' | 'PUBLISHED' | 'FAILED';
  retryCount: number;
  nextRetryAt: string;
  lastError: string | null;
  publishedAt: string | null;
  createdAt: string;
}

export interface CreateServiceCategoryRequest {
  slug: string;
  name: string;
  description?: string;
  basePriceHint?: number;
  currency?: string;
  active?: boolean;
}

export interface UpdateServiceCategoryRequest {
  name?: string;
  description?: string;
  basePriceHint?: number;
  currency?: string;
  active?: boolean;
}
