package com.geopulse.provider.repository;

import com.geopulse.provider.entity.ProviderServiceEntity;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderServiceRepository extends JpaRepository<ProviderServiceEntity, UUID> {

    List<ProviderServiceEntity> findAllByProviderId(UUID providerId);

    List<ProviderServiceEntity> findAllByProviderIdAndActiveTrue(UUID providerId);

    List<ProviderServiceEntity> findAllByProviderIdInAndCategoryIdAndActiveTrue(
        Collection<UUID> providerIds,
        UUID categoryId
    );

    Optional<ProviderServiceEntity> findByProviderIdAndCategoryIdAndActiveTrue(UUID providerId, UUID categoryId);

    void deleteAllByProviderId(UUID providerId);
}
