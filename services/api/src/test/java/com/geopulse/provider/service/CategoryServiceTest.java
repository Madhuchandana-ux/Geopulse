package com.geopulse.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.type.TypeReference;
import com.geopulse.common.cache.CacheService;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private ServiceCategoryRepository categoryRepository;

    @Mock
    private CacheService cacheService;

    private CategoryService categoryService;

    @BeforeEach
    void setUp() {
        categoryService = new CategoryService(categoryRepository, new ProviderMapper(), cacheService);
    }

    @Test
    void listActiveCategoriesShouldLoadThroughCacheServiceWithTenMinuteTtl() {
        ServiceCategoryEntity entity = new ServiceCategoryEntity();
        entity.setId(UUID.randomUUID());
        entity.setSlug("electrical");
        entity.setName("Electrical");
        entity.setBasePriceHint(new BigDecimal("50.00"));
        entity.setCurrency("USD");
        entity.setActive(true);

        when(categoryRepository.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(entity));
        when(cacheService.getOrLoad(
            eq(CategoryService.ACTIVE_CATEGORIES_CACHE_KEY),
            any(TypeReference.class),
            eq(Duration.ofMinutes(10)),
            any()
        )).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Supplier<List<ServiceCategoryDto>> loader = inv.getArgument(3);
            return loader.get();
        });

        List<ServiceCategoryDto> result = categoryService.listActiveCategories();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).slug()).isEqualTo("electrical");
        verify(categoryRepository).findAllByActiveTrueOrderByNameAsc();
    }

    @Test
    void evictActiveCategoriesCacheShouldEvictExpectedKey() {
        categoryService.evictActiveCategoriesCache();
        verify(cacheService).evict(CategoryService.ACTIVE_CATEGORIES_CACHE_KEY);
    }
}
