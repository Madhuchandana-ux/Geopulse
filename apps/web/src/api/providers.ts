import { apiRequest } from './client';
import type {
  LocationUpdateResponse,
  NearbySearchResponse,
  ProviderProfile,
  ServiceCategory,
  UpdateAvailabilityRequest,
  UpdateLocationRequest,
  UpsertProviderProfileRequest,
} from '../types/api';

export interface NearbySearchParams {
  lat: number;
  lng: number;
  categoryId: string;
  radiusKm?: number;
  limit?: number;
}

export const providersApi = {
  listCategories(): Promise<ServiceCategory[]> {
    return apiRequest<ServiceCategory[]>('/categories');
  },

  findNearby(params: NearbySearchParams): Promise<NearbySearchResponse> {
    const query = new URLSearchParams({
      lat: String(params.lat),
      lng: String(params.lng),
      categoryId: params.categoryId,
    });
    if (params.radiusKm !== undefined) {
      query.set('radiusKm', String(params.radiusKm));
    }
    if (params.limit !== undefined) {
      query.set('limit', String(params.limit));
    }
    return apiRequest<NearbySearchResponse>(`/providers/nearby?${query.toString()}`);
  },

  getPublicProfile(providerId: string): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>(`/providers/${providerId}`);
  },

  getMyProfile(): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>('/providers/me/profile');
  },

  createProfile(payload: UpsertProviderProfileRequest): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>('/providers/profile', {
      method: 'POST',
      body: payload,
    });
  },

  updateMyProfile(payload: UpsertProviderProfileRequest): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>('/providers/me/profile', {
      method: 'PUT',
      body: payload,
    });
  },

  updateAvailability(payload: UpdateAvailabilityRequest): Promise<ProviderProfile> {
    return apiRequest<ProviderProfile>('/providers/me/availability', {
      method: 'PATCH',
      body: payload,
    });
  },

  updateLocation(payload: UpdateLocationRequest): Promise<LocationUpdateResponse> {
    return apiRequest<LocationUpdateResponse>('/providers/me/location', {
      method: 'PUT',
      body: payload,
    });
  },
};
