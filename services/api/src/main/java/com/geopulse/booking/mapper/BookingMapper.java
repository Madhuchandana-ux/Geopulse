package com.geopulse.booking.mapper;

import com.geopulse.booking.dto.BookingResponse;
import com.geopulse.booking.dto.BookingStatusHistoryDto;
import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatusHistoryEntity;
import org.springframework.stereotype.Component;

@Component
public class BookingMapper {

    public BookingResponse toResponse(
        BookingEntity entity,
        String providerDisplayName,
        String categoryName
    ) {
        return new BookingResponse(
            entity.getId(),
            entity.getReferenceCode(),
            entity.getCustomerId(),
            entity.getProviderId(),
            providerDisplayName,
            entity.getCategoryId(),
            categoryName,
            entity.getStatus(),
            entity.getServiceAddress(),
            entity.getServiceLatitude(),
            entity.getServiceLongitude(),
            entity.getServiceGeohash(),
            entity.getCustomerNotes(),
            entity.getQuotedAmount(),
            entity.getCurrency(),
            entity.getScheduledAt(),
            entity.getAcceptedAt(),
            entity.getStartedAt(),
            entity.getCompletedAt(),
            entity.getCancelledAt(),
            entity.getCancelledBy(),
            entity.getCancellationReason(),
            entity.getVersion(),
            entity.getCreatedAt(),
            entity.getUpdatedAt()
        );
    }

    public BookingStatusHistoryDto toHistoryDto(BookingStatusHistoryEntity entity) {
        return new BookingStatusHistoryDto(
            entity.getId(),
            entity.getBookingId(),
            entity.getFromStatus(),
            entity.getToStatus(),
            entity.getChangedByUserId(),
            entity.getReason(),
            entity.getCreatedAt()
        );
    }
}
