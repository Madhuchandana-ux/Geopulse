package com.geopulse.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.geopulse.common.cache.CacheService;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProviderServiceTest {

    @Mock
    private ProviderProfileRepository profileRepository;
    @Mock
    private ProviderServiceRepository providerServiceRepository;
    @Mock
    private ServiceCategoryRepository categoryRepository;
    @Mock
    private ProviderHotGeoCache hotGeoCache;
    @Mock
    private CacheService cacheService;

    private ProviderService providerService;

    @BeforeEach
    void setUp() {
        providerService = new ProviderService(
            profileRepository,
            providerServiceRepository,
            categoryRepository,
            new ProviderMapper(),
            hotGeoCache,
            cacheService
        );
    }

    @Test
    void getPublicProfileShouldRedactLocationWhileGetMyProfileRetainsLocation() {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        ProviderProfileEntity profile = new ProviderProfileEntity();
        profile.setId(providerId);
        profile.setUserId(userId);
        profile.setDisplayName("QuickFix Electricals");
        profile.setVerificationStatus(VerificationStatus.VERIFIED);
        profile.setAvailabilityStatus(AvailabilityStatus.BUSY);
        profile.setServiceRadiusKm(BigDecimal.TEN);
        profile.setActiveLatitude(12.9716);
        profile.setActiveLongitude(77.5946);
        profile.setActiveGeohash("tdr1y9t");
        profile.setLocationUpdatedAt(Instant.now());

        ProviderServiceEntity offer = new ProviderServiceEntity();
        offer.setId(UUID.randomUUID());
        offer.setProviderId(providerId);
        offer.setCategoryId(categoryId);
        offer.setBaseRate(new BigDecimal("350.00"));
        offer.setCurrency("INR");
        offer.setActive(true);

        ServiceCategoryEntity cat = new ServiceCategoryEntity();
        cat.setId(categoryId);
        cat.setName("Electrical");

        when(profileRepository.findById(providerId)).thenReturn(Optional.of(profile));
        when(profileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(providerServiceRepository.findAllByProviderIdAndActiveTrue(providerId)).thenReturn(List.of(offer));
        when(providerServiceRepository.findAllByProviderId(providerId)).thenReturn(List.of(offer));
        when(categoryRepository.findAllById(any())).thenReturn(List.of(cat));

        ProviderProfileResponse publicResp = providerService.getPublicProfile(providerId);
        assertThat(publicResp.activeLatitude()).isNull();
        assertThat(publicResp.activeLongitude()).isNull();
        assertThat(publicResp.activeGeohash()).isNull();
        assertThat(publicResp.locationUpdatedAt()).isNull();
        assertThat(publicResp.displayName()).isEqualTo("QuickFix Electricals");

        ProviderProfileResponse ownResp = providerService.getMyProfile(userId);
        assertThat(ownResp.activeLatitude()).isEqualTo(12.9716);
        assertThat(ownResp.activeLongitude()).isEqualTo(77.5946);
        assertThat(ownResp.activeGeohash()).isEqualTo("tdr1y9t");
        assertThat(ownResp.locationUpdatedAt()).isNotNull();
    }
}
