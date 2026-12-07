package com.geopulse.booking.repository;

import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingRepository extends JpaRepository<BookingEntity, UUID> {

    Optional<BookingEntity> findByReferenceCode(String referenceCode);

    Page<BookingEntity> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);

    Page<BookingEntity> findByCustomerIdAndStatusOrderByCreatedAtDesc(
        UUID customerId,
        BookingStatus status,
        Pageable pageable
    );

    Page<BookingEntity> findByProviderIdOrderByCreatedAtDesc(UUID providerId, Pageable pageable);

    Page<BookingEntity> findByProviderIdAndStatusOrderByCreatedAtDesc(
        UUID providerId,
        BookingStatus status,
        Pageable pageable
    );

    Page<BookingEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<BookingEntity> findByStatusOrderByCreatedAtDesc(BookingStatus status, Pageable pageable);

    long countByStatus(BookingStatus status);

    java.util.List<BookingEntity> findByProviderIdAndStatusIn(
        UUID providerId,
        Collection<BookingStatus> statuses
    );

    boolean existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtIsNullAndStatusIn(
        UUID customerId,
        UUID providerId,
        UUID categoryId,
        Collection<BookingStatus> statuses
    );

    boolean existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtAndStatusIn(
        UUID customerId,
        UUID providerId,
        UUID categoryId,
        Instant scheduledAt,
        Collection<BookingStatus> statuses
    );
}
