package com.geopulse.provider.service;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.location.geo.GeoDistanceUtil;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.provider.dto.NearbyProviderDto;
import com.geopulse.provider.dto.NearbySearchResponse;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProviderDiscoveryService {

    private final ProviderProfileRepository profileRepository;
    private final ProviderServiceRepository providerServiceRepository;
    private final ServiceCategoryRepository categoryRepository;
    private final ProviderHotGeoCache hotGeoCache;
    private final GeoPulseProperties properties;
    private final RateLimiterService rateLimiterService;

    public ProviderDiscoveryService(
        ProviderProfileRepository profileRepository,
        ProviderServiceRepository providerServiceRepository,
        ServiceCategoryRepository categoryRepository,
        ProviderHotGeoCache hotGeoCache,
        GeoPulseProperties properties,
        RateLimiterService rateLimiterService
    ) {
        this.profileRepository = profileRepository;
        this.providerServiceRepository = providerServiceRepository;
        this.categoryRepository = categoryRepository;
        this.hotGeoCache = hotGeoCache;
        this.properties = properties;
        this.rateLimiterService = rateLimiterService;
    }

    @Transactional(readOnly = true)
    public NearbySearchResponse findNearby(
        UUID requesterUserId,
        double latitude,
        double longitude,
        Double requestedRadiusKm,
        UUID categoryId,
        Integer requestedLimit
    ) {
        rateLimiterService.checkLimit("nearby-search", requesterUserId.toString(), 60, Duration.ofMinutes(1));
        GeoDistanceUtil.validateCoordinates(latitude, longitude);

        double effectiveRadius = requestedRadiusKm != null
            ? Math.min(Math.max(requestedRadiusKm, 0.5), properties.discovery().maxRadiusKm())
            : properties.discovery().defaultRadiusKm();
        int limit = requestedLimit != null ? Math.min(Math.max(requestedLimit, 1), 50) : 20;

        ServiceCategoryEntity category = categoryRepository.findById(categoryId)
            .filter(ServiceCategoryEntity::isActive)
            .orElseThrow(() -> new ResourceNotFoundException("CATEGORY_NOT_FOUND", "Active service category not found."));

        int precision = GeohashUtil.selectPrecisionForRadiusKm(effectiveRadius);
        String centerCell = GeohashUtil.encode(latitude, longitude, precision);
        List<String> searchCells = GeohashUtil.centerAndNeighbors(centerCell);

        Map<UUID, ProviderProfileEntity> candidates = loadCandidateProfiles(categoryId, precision, searchCells);
        if (candidates.isEmpty()) {
            return new NearbySearchResponse(
                new NearbySearchResponse.SearchCenterDto(latitude, longitude, centerCell),
                effectiveRadius,
                List.of()
            );
        }

        Map<UUID, ProviderServiceEntity> serviceByProvider = providerServiceRepository
            .findAllByProviderIdInAndCategoryIdAndActiveTrue(candidates.keySet(), categoryId)
            .stream()
            .collect(Collectors.toMap(ProviderServiceEntity::getProviderId, Function.identity(), (a, b) -> a));

        Instant staleCutoff = Instant.now().minusSeconds(properties.discovery().staleLocationSeconds());

        List<NearbyProviderDto> results = candidates.values().stream()
            .filter(p -> p.getAvailabilityStatus() == AvailabilityStatus.ONLINE)
            .filter(p -> p.getVerificationStatus() == VerificationStatus.VERIFIED)
            .filter(p -> serviceByProvider.containsKey(p.getId()))
            .map(p -> evaluateCandidate(p, serviceByProvider.get(p.getId()), category, latitude, longitude, effectiveRadius, staleCutoff))
            .flatMap(Optional::stream)
            .sorted(Comparator
                .comparingDouble(NearbyProviderDto::distanceKm)
                .thenComparing(NearbyProviderDto::ratingAvg, Comparator.reverseOrder()))
            .limit(limit)
            .toList();

        return new NearbySearchResponse(
            new NearbySearchResponse.SearchCenterDto(latitude, longitude, centerCell),
            effectiveRadius,
            results
        );
    }

    private Map<UUID, ProviderProfileEntity> loadCandidateProfiles(UUID categoryId, int precision, List<String> searchCells) {
        Optional<Set<UUID>> redisIds = hotGeoCache.findCandidateProviderIds(categoryId, searchCells);
        if (redisIds.isPresent() && !redisIds.get().isEmpty()) {
            Map<UUID, ProviderProfileEntity> map = new LinkedHashMap<>();
            profileRepository.findAllById(redisIds.get()).forEach(p -> map.put(p.getId(), p));
            if (!map.isEmpty()) {
                return map;
            }
        }

        // Fallback to PostgreSQL source of truth when Redis is unavailable or cold
        List<ProviderProfileEntity> dbProfiles = profileRepository.findOnlineVerifiedByCategoryAndGeohashPrefixes(
            categoryId,
            precision,
            searchCells
        );
        Map<UUID, ProviderProfileEntity> map = new LinkedHashMap<>();
        for (ProviderProfileEntity p : dbProfiles) {
            map.put(p.getId(), p);
        }
        return map;
    }

    private Optional<NearbyProviderDto> evaluateCandidate(
        ProviderProfileEntity profile,
        ProviderServiceEntity service,
        ServiceCategoryEntity category,
        double searchLat,
        double searchLng,
        double searchRadiusKm,
        Instant staleCutoff
    ) {
        Optional<ProviderHotGeoCache.HotLocation> hotLoc = hotGeoCache.getHotLocation(profile.getId());
        Double lat = hotLoc.map(ProviderHotGeoCache.HotLocation::lat).orElse(profile.getActiveLatitude());
        Double lng = hotLoc.map(ProviderHotGeoCache.HotLocation::lng).orElse(profile.getActiveLongitude());
        Instant updatedAt = hotLoc.map(ProviderHotGeoCache.HotLocation::updatedAt).orElse(profile.getLocationUpdatedAt());

        if (lat == null || lng == null || updatedAt == null || updatedAt.isBefore(staleCutoff)) {
            return Optional.empty();
        }

        double distanceKm = GeoDistanceUtil.haversineKm(searchLat, searchLng, lat, lng);
        double maxAllowedKm = Math.min(searchRadiusKm, profile.getServiceRadiusKm().doubleValue());
        if (distanceKm > maxAllowedKm) {
            return Optional.empty();
        }

        double roundedDistance = Math.round(distanceKm * 100.0) / 100.0;
        return Optional.of(new NearbyProviderDto(
            profile.getId(),
            profile.getDisplayName(),
            profile.getBio(),
            profile.getRatingAvg(),
            profile.getRatingCount(),
            roundedDistance,
            lat,
            lng,
            profile.getAvailabilityStatus(),
            new NearbyProviderDto.ServiceOfferDto(
                category.getId(),
                category.getName(),
                service.getBaseRate(),
                service.getCurrency()
            ),
            updatedAt
        ));
    }
}
