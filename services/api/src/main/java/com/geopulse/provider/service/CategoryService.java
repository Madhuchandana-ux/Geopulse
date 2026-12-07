package com.geopulse.provider.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.geopulse.common.cache.CacheService;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    public static final String ACTIVE_CATEGORIES_CACHE_KEY = "cache:categories:active";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final ServiceCategoryRepository categoryRepository;
    private final ProviderMapper providerMapper;
    private final CacheService cacheService;

    public CategoryService(
        ServiceCategoryRepository categoryRepository,
        ProviderMapper providerMapper,
        CacheService cacheService
    ) {
        this.categoryRepository = categoryRepository;
        this.providerMapper = providerMapper;
        this.cacheService = cacheService;
    }

    @Transactional(readOnly = true)
    public List<ServiceCategoryDto> listActiveCategories() {
        return cacheService.getOrLoad(
            ACTIVE_CATEGORIES_CACHE_KEY,
            new TypeReference<List<ServiceCategoryDto>>() {},
            CACHE_TTL,
            () -> categoryRepository.findAllByActiveTrueOrderByNameAsc().stream()
                .map(providerMapper::toCategoryDto)
                .toList()
        );
    }

    public void evictActiveCategoriesCache() {
        cacheService.evict(ACTIVE_CATEGORIES_CACHE_KEY);
    }
}
