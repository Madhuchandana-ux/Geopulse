package com.geopulse.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.admin.dto.CreateServiceCategoryRequest;
import com.geopulse.admin.dto.UpdateServiceCategoryRequest;
import com.geopulse.admin.repository.AdminAuditLogRepository;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.outbox.OutboxEventEntity;
import com.geopulse.common.outbox.OutboxEventRepository;
import com.geopulse.common.outbox.OutboxEventStatus;
import com.geopulse.common.outbox.OutboxService;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.mapper.IdentityMapper;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import com.geopulse.provider.service.CategoryService;
import com.geopulse.provider.service.ProviderService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private ProviderProfileRepository providerProfileRepository;
    @Mock
    private ProviderService providerService;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private AdminAuditLogRepository auditLogRepository;
    @Mock
    private OutboxService outboxService;
    @Mock
    private ServiceCategoryRepository categoryRepository;
    @Mock
    private CategoryService categoryService;
    @Mock
    private OutboxEventRepository outboxEventRepository;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(
            userRepository,
            providerProfileRepository,
            providerService,
            bookingRepository,
            auditLogRepository,
            new IdentityMapper(),
            outboxService,
            new ObjectMapper(),
            categoryRepository,
            categoryService,
            new ProviderMapper(),
            outboxEventRepository
        );
    }

    @Test
    void updateUserStatusShouldRejectSelfModification() {
        UUID adminId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN);

        assertThatThrownBy(() -> adminService.updateUserStatus(actor, adminId, UserStatus.SUSPENDED))
            .isInstanceOf(ForbiddenException.class)
            .hasMessageContaining("cannot change their own status");
    }

    @Test
    void updateProviderVerificationShouldPersistVerifiedStatus() {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN);

        ProviderProfileEntity profile = new ProviderProfileEntity();
        profile.setId(providerId);
        profile.setUserId(UUID.randomUUID());
        profile.setDisplayName("QuickFix");
        profile.setVerificationStatus(VerificationStatus.PENDING);

        ProviderProfileResponse response = new ProviderProfileResponse(
            providerId,
            profile.getUserId(),
            "QuickFix",
            null,
            VerificationStatus.VERIFIED,
            AvailabilityStatus.OFFLINE,
            BigDecimal.TEN,
            null,
            null,
            null,
            null,
            BigDecimal.ZERO,
            0,
            List.of(),
            Instant.now()
        );

        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(profile));
        when(providerProfileRepository.save(any(ProviderProfileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(providerService.getPublicProfile(providerId)).thenReturn(response);
        when(outboxService.adminTopic()).thenReturn("geopulse.admin.events");

        ProviderProfileResponse result = adminService.updateProviderVerification(
            actor,
            providerId,
            VerificationStatus.VERIFIED,
            "Documents checked"
        );

        assertThat(result.verificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(profile.getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        verify(auditLogRepository).save(any());
        verify(outboxService).enqueue(any(), any(), any(), any(), any(), any());
    }

    @Test
    void updateUserStatusShouldPersistCustomerSuspension() {
        UUID adminId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN);

        UserEntity customer = new UserEntity();
        customer.setId(customerId);
        customer.setEmail("asha@example.com");
        customer.setFullName("Asha");
        customer.setRole(UserRole.CUSTOMER);
        customer.setStatus(UserStatus.ACTIVE);

        when(userRepository.findById(customerId)).thenReturn(Optional.of(customer));
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(outboxService.adminTopic()).thenReturn("geopulse.admin.events");

        var result = adminService.updateUserStatus(actor, customerId, UserStatus.SUSPENDED);

        assertThat(result.status()).isEqualTo(UserStatus.SUSPENDED);
        verify(auditLogRepository).save(any());
    }

    @Test
    void createAndUpdateCategoryShouldEvictCacheAndWriteAudit() {
        UUID adminId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN);

        when(categoryRepository.existsBySlugIgnoreCase("carpentry")).thenReturn(false);
        when(categoryRepository.save(any(ServiceCategoryEntity.class))).thenAnswer(inv -> {
            ServiceCategoryEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(UUID.randomUUID());
            }
            return entity;
        });
        when(outboxService.adminTopic()).thenReturn("geopulse.admin.events");

        var created = adminService.createCategory(
            actor,
            new CreateServiceCategoryRequest("carpentry", "Carpentry", "Woodwork", new BigDecimal("55.00"), "USD", true)
        );
        assertThat(created.slug()).isEqualTo("carpentry");
        assertThat(created.active()).isTrue();
        verify(categoryService).evictActiveCategoriesCache();

        ServiceCategoryEntity existing = new ServiceCategoryEntity();
        existing.setId(created.id());
        existing.setSlug("carpentry");
        existing.setName("Carpentry");
        existing.setCurrency("USD");
        existing.setActive(true);
        when(categoryRepository.findById(created.id())).thenReturn(Optional.of(existing));

        var updated = adminService.updateCategory(
            actor,
            created.id(),
            new UpdateServiceCategoryRequest("Custom Carpentry", null, null, null, false)
        );
        assertThat(updated.name()).isEqualTo("Custom Carpentry");
        assertThat(updated.active()).isFalse();
    }

    @Test
    void retryOutboxEventShouldRequeueFailedAndRejectNonFailed() {
        UUID adminId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN);

        OutboxEventEntity failed = new OutboxEventEntity();
        failed.setId(eventId);
        failed.setAggregateType("BOOKING");
        failed.setAggregateId(UUID.randomUUID());
        failed.setEventType("BOOKING_CREATED");
        failed.setTopic("geopulse.booking.events");
        failed.setPartitionKey("pk");
        failed.setPayload("{}");
        failed.setStatus(OutboxEventStatus.FAILED);
        failed.setRetryCount(5);
        failed.setLastError("timeout");

        when(outboxEventRepository.findById(eventId)).thenReturn(Optional.of(failed));
        when(outboxEventRepository.save(any(OutboxEventEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        var requeued = adminService.retryOutboxEvent(actor, eventId);
        assertThat(requeued.status()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(requeued.retryCount()).isZero();
        assertThat(requeued.lastError()).isNull();

        assertThatThrownBy(() -> adminService.retryOutboxEvent(actor, eventId))
            .isInstanceOf(ConflictException.class);
    }

    @Test
    void analyticsOverviewShouldComputeRatesAcrossStatuses() {
        when(userRepository.count()).thenReturn(10L);
        when(userRepository.countByRole(UserRole.CUSTOMER)).thenReturn(6L);
        when(userRepository.countByRole(UserRole.PROVIDER)).thenReturn(3L);
        when(userRepository.countByRole(UserRole.ADMIN)).thenReturn(1L);
        when(providerProfileRepository.countByVerificationStatus(VerificationStatus.PENDING)).thenReturn(1L);
        when(providerProfileRepository.countByVerificationStatus(VerificationStatus.VERIFIED)).thenReturn(2L);
        when(providerProfileRepository.countByAvailabilityStatusAndVerificationStatus(
            AvailabilityStatus.ONLINE,
            VerificationStatus.VERIFIED
        )).thenReturn(1L);
        when(bookingRepository.countByStatus(any())).thenReturn(0L);
        when(bookingRepository.countByStatus(BookingStatus.COMPLETED)).thenReturn(3L);
        when(bookingRepository.countByStatus(BookingStatus.CANCELLED)).thenReturn(1L);
        when(outboxEventRepository.countByStatus(any())).thenReturn(0L);
        when(outboxEventRepository.countByStatus(OutboxEventStatus.FAILED)).thenReturn(1L);

        var overview = adminService.analyticsOverview();

        assertThat(overview.totalBookings()).isEqualTo(4L);
        assertThat(overview.completionRatePercent()).isEqualTo(75.0);
        assertThat(overview.cancellationRatePercent()).isEqualTo(25.0);
        assertThat(overview.onlineVerifiedProviders()).isEqualTo(1L);
        assertThat(overview.failedOutboxEvents()).isEqualTo(1L);
    }
}
