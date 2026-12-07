package com.geopulse.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.provider.dto.NearbySearchResponse;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProviderDiscoveryServiceTest {

    @Mock
    private ProviderProfileRepository profileRepository;
    @Mock
    private ProviderServiceRepository providerServiceRepository;
    @Mock
    private ServiceCategoryRepository categoryRepository;
    @Mock
    private ProviderHotGeoCache hotGeoCache;
    @Mock
    private RateLimiterService rateLimiterService;

    private ProviderDiscoveryService discoveryService;

    @BeforeEach
    void setUp() {
        GeoPulseProperties props = new GeoPulseProperties(
            new GeoPulseProperties.Cors(List.of("http://localhost:5173")),
            new GeoPulseProperties.Security(
                new GeoPulseProperties.Security.Jwt("0123456789abcdef0123456789abcdef0123456789abcdef", 900, 604800),
                new GeoPulseProperties.Security.Cookie(false, "Lax")
            ),
            new GeoPulseProperties.Discovery(300, 5.0, 25.0),
            new GeoPulseProperties.Location(15, 50.0, 300),
            new GeoPulseProperties.Outbox(1000, 50, 5),
            new GeoPulseProperties.Kafka(new GeoPulseProperties.Kafka.Topics("b", "p", "l", "a"))
        );
        discoveryService = new ProviderDiscoveryService(
            profileRepository,
            providerServiceRepository,
            categoryRepository,
            hotGeoCache,
            props,
            rateLimiterService
        );
    }

    @Test
    void findNearbyShouldUseRedisCandidatesAndFilterByRadiusAndStaleness() {
        UUID requesterId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        ServiceCategoryEntity category = activeCategory(categoryId, "Electrical");
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(category));

        UUID nearId = UUID.randomUUID();
        UUID staleId = UUID.randomUUID();
        UUID outOfProviderRadiusId = UUID.randomUUID();

        Instant freshNow = Instant.now();
        ProviderProfileEntity near = profile(nearId, "Near Pro", VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE,
            10.0, 12.9750, 77.5950, freshNow, new BigDecimal("4.80"), 12);
        ProviderProfileEntity stale = profile(staleId, "Stale Pro", VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE,
            10.0, 12.9720, 77.5948, freshNow.minusSeconds(600), new BigDecimal("4.90"), 20);
        ProviderProfileEntity narrowRadius = profile(outOfProviderRadiusId, "Narrow Pro", VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE,
            0.5, 12.9900, 77.6100, freshNow, new BigDecimal("5.00"), 3);

        when(hotGeoCache.findCandidateProviderIds(eq(categoryId), anyList()))
            .thenReturn(Optional.of(Set.of(nearId, staleId, outOfProviderRadiusId)));
        when(profileRepository.findAllById(Set.of(nearId, staleId, outOfProviderRadiusId)))
            .thenReturn(List.of(near, stale, narrowRadius));

        when(providerServiceRepository.findAllByProviderIdInAndCategoryIdAndActiveTrue(any(), eq(categoryId)))
            .thenReturn(List.of(
                offer(nearId, categoryId, "350.00"),
                offer(staleId, categoryId, "400.00"),
                offer(outOfProviderRadiusId, categoryId, "300.00")
            ));

        when(hotGeoCache.getHotLocation(nearId))
            .thenReturn(Optional.of(new ProviderHotGeoCache.HotLocation(12.9750, 77.5950, "tdr1y9", freshNow)));
        when(hotGeoCache.getHotLocation(staleId)).thenReturn(Optional.empty());
        when(hotGeoCache.getHotLocation(outOfProviderRadiusId)).thenReturn(Optional.empty());

        NearbySearchResponse response = discoveryService.findNearby(requesterId, 12.9716, 77.5946, 5.0, categoryId, 10);

        assertThat(response.radiusKm()).isEqualTo(5.0);
        assertThat(response.providers()).hasSize(1);
        assertThat(response.providers().get(0).providerId()).isEqualTo(nearId);
        assertThat(response.providers().get(0).service().categoryName()).isEqualTo("Electrical");
    }

    @Test
    void findNearbyShouldFallbackToDatabaseWhenRedisUnavailable() {
        UUID requesterId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Plumbing")));

        UUID dbProviderId = UUID.randomUUID();
        Instant freshNow = Instant.now();
        ProviderProfileEntity dbProvider = profile(dbProviderId, "DB Plumber", VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE,
            15.0, 12.9730, 77.5960, freshNow, new BigDecimal("4.50"), 8);

        when(hotGeoCache.findCandidateProviderIds(eq(categoryId), anyList())).thenReturn(Optional.empty());
        when(profileRepository.findOnlineVerifiedByCategoryAndGeohashPrefixes(eq(categoryId), anyInt(), anyList()))
            .thenReturn(List.of(dbProvider));
        when(providerServiceRepository.findAllByProviderIdInAndCategoryIdAndActiveTrue(Set.of(dbProviderId), categoryId))
            .thenReturn(List.of(offer(dbProviderId, categoryId, "250.00")));
        when(hotGeoCache.getHotLocation(dbProviderId)).thenReturn(Optional.empty());

        NearbySearchResponse response = discoveryService.findNearby(requesterId, 12.9716, 77.5946, null, categoryId, null);

        verify(profileRepository).findOnlineVerifiedByCategoryAndGeohashPrefixes(eq(categoryId), eq(5), anyList());
        assertThat(response.providers()).hasSize(1);
        assertThat(response.providers().get(0).displayName()).isEqualTo("DB Plumber");
    }

    @Test
    void findNearbyShouldThrowWhenCategoryMissing() {
        UUID categoryId = UUID.randomUUID();
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> discoveryService.findNearby(UUID.randomUUID(), 12.9716, 77.5946, 5.0, categoryId, 10))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    private static ServiceCategoryEntity activeCategory(UUID id, String name) {
        ServiceCategoryEntity cat = new ServiceCategoryEntity();
        cat.setId(id);
        cat.setSlug(name.toLowerCase());
        cat.setName(name);
        cat.setActive(true);
        return cat;
    }

    private static ProviderProfileEntity profile(
        UUID id,
        String displayName,
        VerificationStatus verification,
        AvailabilityStatus availability,
        double radiusKm,
        double lat,
        double lng,
        Instant updatedAt,
        BigDecimal ratingAvg,
        int ratingCount
    ) {
        ProviderProfileEntity p = new ProviderProfileEntity();
        p.setId(id);
        p.setUserId(UUID.randomUUID());
        p.setDisplayName(displayName);
        p.setVerificationStatus(verification);
        p.setAvailabilityStatus(availability);
        p.setServiceRadiusKm(BigDecimal.valueOf(radiusKm));
        p.setActiveLatitude(lat);
        p.setActiveLongitude(lng);
        p.setActiveGeohash(GeohashUtil.encode(lat, lng, 7));
        p.setLocationUpdatedAt(updatedAt);
        p.setRatingAvg(ratingAvg);
        p.setRatingCount(ratingCount);
        return p;
    }

    private static ProviderServiceEntity offer(UUID providerId, UUID categoryId, String rate) {
        ProviderServiceEntity entity = new ProviderServiceEntity();
        entity.setId(UUID.randomUUID());
        entity.setProviderId(providerId);
        entity.setCategoryId(categoryId);
        entity.setBaseRate(new BigDecimal(rate));
        entity.setCurrency("INR");
        entity.setActive(true);
        return entity;
    }
}
