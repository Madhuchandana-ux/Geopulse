package com.geopulse.provider.service;

import com.geopulse.common.cache.CacheService;
import com.geopulse.common.exception.BusinessException;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.location.geo.GeoDistanceUtil;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.provider.dto.CreateProviderProfileRequest;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ProviderServiceItemRequest;
import com.geopulse.provider.dto.UpdateAvailabilityRequest;
import com.geopulse.provider.dto.UpdateProviderProfileRequest;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ProviderService {

    public static String profileSummaryCacheKey(UUID providerId) {
        return "cache:provider:summary:" + providerId;
    }

    private final ProviderProfileRepository profileRepository;
    private final ProviderServiceRepository providerServiceRepository;
    private final ServiceCategoryRepository categoryRepository;
    private final ProviderMapper providerMapper;
    private final ProviderHotGeoCache hotGeoCache;
    private final CacheService cacheService;

    public ProviderService(
        ProviderProfileRepository profileRepository,
        ProviderServiceRepository providerServiceRepository,
        ServiceCategoryRepository categoryRepository,
        ProviderMapper providerMapper,
        ProviderHotGeoCache hotGeoCache,
        CacheService cacheService
    ) {
        this.profileRepository = profileRepository;
        this.providerServiceRepository = providerServiceRepository;
        this.categoryRepository = categoryRepository;
        this.providerMapper = providerMapper;
        this.hotGeoCache = hotGeoCache;
        this.cacheService = cacheService;
    }

    @Transactional
    public ProviderProfileResponse createProfile(UUID userId, CreateProviderProfileRequest request) {
        if (profileRepository.existsByUserId(userId)) {
            throw new ConflictException("PROVIDER_PROFILE_EXISTS", "Provider profile already exists for this user.");
        }

        ProviderProfileEntity profile = new ProviderProfileEntity();
        profile.setUserId(userId);
        profile.setDisplayName(request.displayName().trim());
        profile.setBio(request.bio() == null ? null : request.bio().trim());
        profile.setServiceRadiusKm(request.serviceRadiusKm());
        profile.setVerificationStatus(VerificationStatus.PENDING);
        profile.setAvailabilityStatus(AvailabilityStatus.OFFLINE);
        profileRepository.save(profile);

        List<ProviderServiceEntity> savedServices = replaceServices(profile.getId(), request.services());
        return toResponse(profile, savedServices);
    }

    @Transactional(readOnly = true)
    public ProviderProfileResponse getMyProfile(UUID userId) {
        ProviderProfileEntity profile = profileRepository.findByUserId(userId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_PROFILE_NOT_FOUND", "Provider profile not found."));
        List<ProviderServiceEntity> services = providerServiceRepository.findAllByProviderId(profile.getId());
        return toResponse(profile, services);
    }

    @Transactional(readOnly = true)
    public ProviderProfileResponse getPublicProfile(UUID providerId) {
        ProviderProfileEntity profile = profileRepository.findById(providerId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Provider not found."));
        List<ProviderServiceEntity> services = providerServiceRepository.findAllByProviderIdAndActiveTrue(profile.getId());
        List<UUID> catIds = services.stream().map(ProviderServiceEntity::getCategoryId).distinct().toList();
        Map<UUID, ServiceCategoryEntity> categoryMap = categoryRepository.findAllById(catIds).stream()
            .collect(Collectors.toMap(ServiceCategoryEntity::getId, Function.identity()));
        return providerMapper.toPublicProfileResponse(profile, services, categoryMap);
    }

    @Transactional
    public ProviderProfileResponse updateMyProfile(UUID userId, UpdateProviderProfileRequest request) {
        ProviderProfileEntity profile = profileRepository.findByUserId(userId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_PROFILE_NOT_FOUND", "Provider profile not found."));

        profile.setDisplayName(request.displayName().trim());
        profile.setBio(request.bio() == null ? null : request.bio().trim());
        profile.setServiceRadiusKm(request.serviceRadiusKm());
        profileRepository.save(profile);

        List<ProviderServiceEntity> savedServices = replaceServices(profile.getId(), request.services());
        runAfterCommit(() -> cacheService.evict(profileSummaryCacheKey(profile.getId())));
        return toResponse(profile, savedServices);
    }

    @Transactional
    public ProviderProfileResponse updateAvailability(UUID userId, UpdateAvailabilityRequest request) {
        ProviderProfileEntity profile = profileRepository.findByUserId(userId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_PROFILE_NOT_FOUND", "Provider profile not found."));

        if (request.availabilityStatus() == AvailabilityStatus.ONLINE
            && profile.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new ForbiddenException(
                "PROVIDER_NOT_VERIFIED",
                "Only verified providers can go ONLINE."
            );
        }

        if (request.latitude() != null && request.longitude() != null) {
            GeoDistanceUtil.validateCoordinates(request.latitude(), request.longitude());
            String geohash7 = GeohashUtil.encode(request.latitude(), request.longitude(), 7);
            profile.setActiveLatitude(request.latitude());
            profile.setActiveLongitude(request.longitude());
            profile.setActiveGeohash(geohash7);
            profile.setLocationUpdatedAt(Instant.now());
        } else if (request.availabilityStatus() == AvailabilityStatus.ONLINE
            && (profile.getActiveLatitude() == null || profile.getActiveLongitude() == null)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "LOCATION_REQUIRED",
                "Latitude and longitude are required to go ONLINE."
            );
        }

        profile.setAvailabilityStatus(request.availabilityStatus());
        profileRepository.save(profile);

        List<ProviderServiceEntity> services = providerServiceRepository.findAllByProviderIdAndActiveTrue(profile.getId());
        List<UUID> categoryIds = services.stream().map(ProviderServiceEntity::getCategoryId).toList();

        runAfterCommit(() -> {
            cacheService.evict(profileSummaryCacheKey(profile.getId()));
            if (profile.getAvailabilityStatus() == AvailabilityStatus.ONLINE) {
                hotGeoCache.updateHotLocation(
                    profile.getId(),
                    categoryIds,
                    profile.getActiveLatitude(),
                    profile.getActiveLongitude(),
                    profile.getActiveGeohash(),
                    profile.getLocationUpdatedAt() != null ? profile.getLocationUpdatedAt() : Instant.now()
                );
            } else {
                hotGeoCache.removeHotLocation(profile.getId(), categoryIds);
            }
        });

        return toResponse(profile, services);
    }

    private List<ProviderServiceEntity> replaceServices(UUID providerId, List<ProviderServiceItemRequest> items) {
        List<UUID> categoryIds = items.stream().map(ProviderServiceItemRequest::categoryId).distinct().toList();
        Map<UUID, ServiceCategoryEntity> foundCategories = categoryRepository.findAllById(categoryIds).stream()
            .filter(ServiceCategoryEntity::isActive)
            .collect(Collectors.toMap(ServiceCategoryEntity::getId, Function.identity()));

        if (foundCategories.size() != categoryIds.size()) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "INVALID_CATEGORY",
                "One or more service categories do not exist or are inactive."
            );
        }

        providerServiceRepository.deleteAllByProviderId(providerId);
        providerServiceRepository.flush();

        List<ProviderServiceEntity> entities = items.stream().map(item -> {
            ProviderServiceEntity entity = new ProviderServiceEntity();
            entity.setProviderId(providerId);
            entity.setCategoryId(item.categoryId());
            entity.setBaseRate(item.baseRate());
            entity.setCurrency(item.currency() == null ? "USD" : item.currency().toUpperCase(Locale.ROOT));
            entity.setActive(true);
            return entity;
        }).toList();

        return providerServiceRepository.saveAll(entities);
    }

    private ProviderProfileResponse toResponse(ProviderProfileEntity profile, List<ProviderServiceEntity> services) {
        List<UUID> catIds = services.stream().map(ProviderServiceEntity::getCategoryId).distinct().toList();
        Map<UUID, ServiceCategoryEntity> categoryMap = categoryRepository.findAllById(catIds).stream()
            .collect(Collectors.toMap(ServiceCategoryEntity::getId, Function.identity()));
        return providerMapper.toProfileResponse(profile, services, categoryMap);
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
