package com.geopulse.booking.repository;

import com.geopulse.booking.entity.BookingStatusHistoryEntity;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingStatusHistoryRepository extends JpaRepository<BookingStatusHistoryEntity, UUID> {

    List<BookingStatusHistoryEntity> findByBookingIdOrderByCreatedAtAsc(UUID bookingId);
}
