package com.geopulse.booking.repository;

import com.geopulse.booking.entity.IdempotencyKeyEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyEntity, UUID> {

    Optional<IdempotencyKeyEntity> findByUserIdAndRequestPathAndIdempotencyKey(
        UUID userId,
        String requestPath,
        String idempotencyKey
    );
}
