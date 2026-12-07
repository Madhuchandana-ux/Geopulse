package com.geopulse.booking.controller;

import com.geopulse.booking.dto.BookingActionReasonRequest;
import com.geopulse.booking.dto.BookingResponse;
import com.geopulse.booking.dto.BookingStatusHistoryDto;
import com.geopulse.booking.dto.CreateBookingRequest;
import com.geopulse.booking.dto.UpdateBookingStatusRequest;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.service.BookingService;
import com.geopulse.booking.service.BookingService.IdempotentBookingResult;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for booking creation, dispatch lifecycle, history, and cancellation.
 */
@RestController
@RequestMapping("/api/v1/bookings")
public class BookingController {

    private static final String CREATE_BOOKING_PATH = "/api/v1/bookings";

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<BookingResponse> createBooking(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        @Valid @RequestBody CreateBookingRequest request
    ) {
        IdempotentBookingResult result = bookingService.createBooking(
            user.userId(),
            idempotencyKey,
            CREATE_BOOKING_PATH,
            request
        );
        return ResponseEntity.status(result.responseStatus()).body(result.booking());
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER', 'ADMIN')")
    public ResponseEntity<PageResponse<BookingResponse>> listBookings(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        BookingStatus parsedStatus = BookingStatus.fromFilterParam(status);
        return ResponseEntity.ok(bookingService.listBookings(user, parsedStatus, page, size));
    }

    @GetMapping("/incoming")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<PageResponse<BookingResponse>> listIncomingBookings(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(bookingService.listBookings(user, BookingStatus.REQUESTED, page, size));
    }

    @GetMapping("/{bookingId}")
    public ResponseEntity<BookingResponse> getBooking(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId
    ) {
        return ResponseEntity.ok(bookingService.getBooking(user, bookingId));
    }

    @GetMapping("/{bookingId}/history")
    public ResponseEntity<List<BookingStatusHistoryDto>> getBookingHistory(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId
    ) {
        return ResponseEntity.ok(bookingService.getBookingHistory(user, bookingId));
    }

    @PostMapping("/{bookingId}/accept")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> acceptBooking(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId
    ) {
        return ResponseEntity.ok(bookingService.acceptBooking(user.userId(), bookingId));
    }

    @PostMapping("/{bookingId}/reject")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> rejectBooking(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId,
        @Valid @RequestBody(required = false) BookingActionReasonRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(bookingService.rejectBooking(user.userId(), bookingId, reason));
    }

    @PostMapping("/{bookingId}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER', 'ADMIN')")
    public ResponseEntity<BookingResponse> cancelBooking(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId,
        @Valid @RequestBody(required = false) BookingActionReasonRequest request
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(bookingService.cancelBooking(user, bookingId, reason));
    }

    @PatchMapping("/{bookingId}/status")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingResponse> updateStatus(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID bookingId,
        @Valid @RequestBody UpdateBookingStatusRequest request
    ) {
        return ResponseEntity.ok(
            bookingService.updateProgress(user.userId(), bookingId, request.status(), request.reason())
        );
    }
}
