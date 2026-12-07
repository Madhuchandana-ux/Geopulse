package com.geopulse.admin.controller;

import com.geopulse.admin.dto.AdminAnalyticsOverviewDto;
import com.geopulse.admin.dto.AdminAuditLogDto;
import com.geopulse.admin.dto.AdminStatsDto;
import com.geopulse.admin.dto.CreateServiceCategoryRequest;
import com.geopulse.admin.dto.OutboxEventDto;
import com.geopulse.admin.dto.UpdateProviderVerificationRequest;
import com.geopulse.admin.dto.UpdateServiceCategoryRequest;
import com.geopulse.admin.dto.UpdateUserStatusRequest;
import com.geopulse.admin.service.AdminService;
import com.geopulse.booking.dto.BookingResponse;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.service.BookingService;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.VerificationStatus;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;
    private final BookingService bookingService;

    public AdminController(AdminService adminService, BookingService bookingService) {
        this.adminService = adminService;
        this.bookingService = bookingService;
    }

    @GetMapping("/stats")
    public ResponseEntity<AdminStatsDto> stats() {
        return ResponseEntity.ok(adminService.stats());
    }

    @GetMapping("/analytics/overview")
    public ResponseEntity<AdminAnalyticsOverviewDto> analyticsOverview() {
        return ResponseEntity.ok(adminService.analyticsOverview());
    }

    @GetMapping("/users")
    public ResponseEntity<PageResponse<UserSummaryDto>> listUsers(
        @RequestParam(required = false) UserRole role,
        @RequestParam(required = false) UserStatus status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(adminService.listUsers(role, status, page, size));
    }

    @PatchMapping("/users/{userId}/status")
    public ResponseEntity<UserSummaryDto> updateUserStatus(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @PathVariable UUID userId,
        @Valid @RequestBody UpdateUserStatusRequest request
    ) {
        return ResponseEntity.ok(adminService.updateUserStatus(actor, userId, request.status()));
    }

    @GetMapping("/providers")
    public ResponseEntity<PageResponse<ProviderProfileResponse>> listProviders(
        @RequestParam(required = false) VerificationStatus verificationStatus,
        @RequestParam(required = false) AvailabilityStatus availabilityStatus,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(adminService.listProviders(verificationStatus, availabilityStatus, page, size));
    }

    @PatchMapping("/providers/{providerId}/verification")
    public ResponseEntity<ProviderProfileResponse> updateProviderVerification(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @PathVariable UUID providerId,
        @Valid @RequestBody UpdateProviderVerificationRequest request
    ) {
        return ResponseEntity.ok(
            adminService.updateProviderVerification(actor, providerId, request.status(), request.reason())
        );
    }

    @GetMapping("/categories")
    public ResponseEntity<List<ServiceCategoryDto>> listCategories() {
        return ResponseEntity.ok(adminService.listAllCategories());
    }

    @PostMapping("/categories")
    public ResponseEntity<ServiceCategoryDto> createCategory(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @Valid @RequestBody CreateServiceCategoryRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(adminService.createCategory(actor, request));
    }

    @PatchMapping("/categories/{categoryId}")
    public ResponseEntity<ServiceCategoryDto> updateCategory(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @PathVariable UUID categoryId,
        @Valid @RequestBody UpdateServiceCategoryRequest request
    ) {
        return ResponseEntity.ok(adminService.updateCategory(actor, categoryId, request));
    }

    @GetMapping("/bookings")
    public ResponseEntity<PageResponse<BookingResponse>> listBookings(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        BookingStatus parsedStatus = BookingStatus.fromFilterParam(status);
        return ResponseEntity.ok(bookingService.listBookings(actor, parsedStatus, page, size));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<PageResponse<AdminAuditLogDto>> listAuditLogs(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(adminService.listAuditLogs(page, size));
    }

    @GetMapping("/outbox/failed")
    public ResponseEntity<PageResponse<OutboxEventDto>> listFailedOutboxEvents(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(adminService.listFailedOutboxEvents(page, size));
    }

    @PostMapping("/outbox/{eventId}/retry")
    public ResponseEntity<OutboxEventDto> retryOutboxEvent(
        @AuthenticationPrincipal AuthenticatedUser actor,
        @PathVariable UUID eventId
    ) {
        return ResponseEntity.ok(adminService.retryOutboxEvent(actor, eventId));
    }
}
