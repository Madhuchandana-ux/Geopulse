package com.geopulse.provider.repository;

import com.geopulse.provider.entity.ServiceCategoryEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceCategoryRepository extends JpaRepository<ServiceCategoryEntity, UUID> {

    Optional<ServiceCategoryEntity> findBySlugIgnoreCase(String slug);

    List<ServiceCategoryEntity> findAllByActiveTrueOrderByNameAsc();

    List<ServiceCategoryEntity> findAllByOrderByNameAsc();

    boolean existsBySlugIgnoreCase(String slug);
}
