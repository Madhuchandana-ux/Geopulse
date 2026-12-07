package com.geopulse.provider.repository;

import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.VerificationStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProviderProfileRepository extends JpaRepository<ProviderProfileEntity, UUID> {

    Optional<ProviderProfileEntity> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    Page<ProviderProfileEntity> findByVerificationStatus(VerificationStatus status, Pageable pageable);

    long countByVerificationStatus(VerificationStatus status);

    Page<ProviderProfileEntity> findByAvailabilityStatus(AvailabilityStatus status, Pageable pageable);

    Page<ProviderProfileEntity> findByVerificationStatusAndAvailabilityStatus(
        VerificationStatus verificationStatus,
        AvailabilityStatus availabilityStatus,
        Pageable pageable
    );

    long countByAvailabilityStatusAndVerificationStatus(AvailabilityStatus availability, VerificationStatus verification);

    @Query("""
        SELECT DISTINCT p
        FROM ProviderProfileEntity p
        JOIN ProviderServiceEntity ps ON ps.providerId = p.id
        WHERE p.availabilityStatus = com.geopulse.provider.entity.AvailabilityStatus.ONLINE
          AND p.verificationStatus = com.geopulse.provider.entity.VerificationStatus.VERIFIED
          AND ps.categoryId = :categoryId
          AND ps.active = true
          AND p.activeGeohash IS NOT NULL
          AND p.activeLatitude IS NOT NULL
          AND p.activeLongitude IS NOT NULL
          AND SUBSTRING(p.activeGeohash, 1, :prefixLen) IN :prefixes
        """)
    List<ProviderProfileEntity> findOnlineVerifiedByCategoryAndGeohashPrefixes(
        @Param("categoryId") UUID categoryId,
        @Param("prefixLen") int prefixLen,
        @Param("prefixes") Collection<String> prefixes
    );
}
