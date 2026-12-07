package com.geopulse.provider.mapper;

import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ProviderServiceDto;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class ProviderMapper {

    public ServiceCategoryDto toCategoryDto(ServiceCategoryEntity entity) {
        return new ServiceCategoryDto(
            entity.getId(),
            entity.getSlug(),
            entity.getName(),
            entity.getDescription(),
            entity.getBasePriceHint(),
            entity.getCurrency(),
            entity.isActive()
        );
    }

    public ProviderProfileResponse toProfileResponse(
        ProviderProfileEntity profile,
        List<ProviderServiceEntity> services,
        Map<UUID, ServiceCategoryEntity> categoryMap
    ) {
        List<ProviderServiceDto> serviceDtos = services.stream()
            .map(s -> {
                ServiceCategoryEntity cat = categoryMap.get(s.getCategoryId());
                return new ProviderServiceDto(
                    s.getId(),
                    s.getCategoryId(),
                    cat != null ? cat.getName() : "Unknown",
                    s.getBaseRate(),
                    s.getCurrency(),
                    s.isActive()
                );
            })
            .toList();

        return new ProviderProfileResponse(
            profile.getId(),
            profile.getUserId(),
            profile.getDisplayName(),
            profile.getBio(),
            profile.getVerificationStatus(),
            profile.getAvailabilityStatus(),
            profile.getServiceRadiusKm(),
            profile.getActiveLatitude(),
            profile.getActiveLongitude(),
            profile.getActiveGeohash(),
            profile.getLocationUpdatedAt(),
            profile.getRatingAvg(),
            profile.getRatingCount(),
            serviceDtos,
            profile.getCreatedAt()
        );
    }

    /**
     * Maps a provider profile for public viewing without exposing live or last-known GPS coordinates.
     */
    public ProviderProfileResponse toPublicProfileResponse(
        ProviderProfileEntity profile,
        List<ProviderServiceEntity> services,
        Map<UUID, ServiceCategoryEntity> categoryMap
    ) {
        ProviderProfileResponse full = toProfileResponse(profile, services, categoryMap);
        return new ProviderProfileResponse(
            full.id(),
            full.userId(),
            full.displayName(),
            full.bio(),
            full.verificationStatus(),
            full.availabilityStatus(),
            full.serviceRadiusKm(),
            null,
            null,
            null,
            null,
            full.ratingAvg(),
            full.ratingCount(),
            full.services(),
            full.createdAt()
        );
    }
}
