package com.geopulse.location.repository;

import com.geopulse.location.entity.ProviderLocationHistoryEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderLocationHistoryRepository extends JpaRepository<ProviderLocationHistoryEntity, UUID> {

    Optional<ProviderLocationHistoryEntity> findTopByProviderIdOrderByRecordedAtDesc(UUID providerId);

    List<ProviderLocationHistoryEntity> findByBookingIdOrderByRecordedAtAsc(UUID bookingId);
}
