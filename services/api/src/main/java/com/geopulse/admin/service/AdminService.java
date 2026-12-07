package com.geopulse.admin.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.admin.dto.AdminAnalyticsOverviewDto;
import com.geopulse.admin.dto.AdminAuditLogDto;
import com.geopulse.admin.dto.AdminStatsDto;
import com.geopulse.admin.dto.CreateServiceCategoryRequest;
import com.geopulse.admin.dto.OutboxEventDto;
import com.geopulse.admin.dto.UpdateServiceCategoryRequest;
import com.geopulse.admin.entity.AdminAuditLogEntity;
import com.geopulse.admin.repository.AdminAuditLogRepository;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.BusinessException;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.outbox.OutboxEventEntity;
import com.geopulse.common.outbox.OutboxEventRepository;
import com.geopulse.common.outbox.OutboxEventStatus;
import com.geopulse.common.outbox.OutboxService;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.mapper.IdentityMapper;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.mapper.ProviderMapper;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import com.geopulse.provider.service.CategoryService;
import com.geopulse.provider.service.ProviderService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminService {

    private final UserRepository userRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderService providerService;
    private final BookingRepository bookingRepository;
    private final AdminAuditLogRepository auditLogRepository;
    private final IdentityMapper identityMapper;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final ServiceCategoryRepository categoryRepository;
    private final CategoryService categoryService;
    private final ProviderMapper providerMapper;
    private final OutboxEventRepository outboxEventRepository;

    public AdminService(
        UserRepository userRepository,
        ProviderProfileRepository providerProfileRepository,
        ProviderService providerService,
        BookingRepository bookingRepository,
        AdminAuditLogRepository auditLogRepository,
        IdentityMapper identityMapper,
        OutboxService outboxService,
        ObjectMapper objectMapper,
        ServiceCategoryRepository categoryRepository,
        CategoryService categoryService,
        ProviderMapper providerMapper,
        OutboxEventRepository outboxEventRepository
    ) {
        this.userRepository = userRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.providerService = providerService;
        this.bookingRepository = bookingRepository;
        this.auditLogRepository = auditLogRepository;
        this.identityMapper = identityMapper;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper;
        this.categoryRepository = categoryRepository;
        this.categoryService = categoryService;
        this.providerMapper = providerMapper;
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserSummaryDto> listUsers(UserRole role, UserStatus status, int page, int size) {
        var pageable = pageRequest(page, size, "createdAt");
        Page<UserEntity> result;
        if (role != null && status != null) {
            result = userRepository.findByRoleAndStatus(role, status, pageable);
        } else if (role != null) {
            result = userRepository.findByRole(role, pageable);
        } else if (status != null) {
            result = userRepository.findByStatus(status, pageable);
        } else {
            result = userRepository.findAll(pageable);
        }
        return PageResponse.from(result.map(identityMapper::toSummary));
    }

    @Transactional(readOnly = true)
    public PageResponse<ProviderProfileResponse> listProviders(
        VerificationStatus verificationStatus,
        AvailabilityStatus availabilityStatus,
        int page,
        int size
    ) {
        var pageable = pageRequest(page, size, "createdAt");
        Page<ProviderProfileEntity> result;
        if (verificationStatus != null && availabilityStatus != null) {
            result = providerProfileRepository.findByVerificationStatusAndAvailabilityStatus(
                verificationStatus,
                availabilityStatus,
                pageable
            );
        } else if (verificationStatus != null) {
            result = providerProfileRepository.findByVerificationStatus(verificationStatus, pageable);
        } else if (availabilityStatus != null) {
            result = providerProfileRepository.findByAvailabilityStatus(availabilityStatus, pageable);
        } else {
            result = providerProfileRepository.findAll(pageable);
        }
        return PageResponse.from(result.map(profile -> providerService.getPublicProfile(profile.getId())));
    }

    @Transactional
    public UserSummaryDto updateUserStatus(AuthenticatedUser actor, UUID userId, UserStatus status) {
        if (actor.userId().equals(userId)) {
            throw new ForbiddenException("ADMIN_SELF_STATUS_FORBIDDEN", "Administrators cannot change their own status.");
        }
        UserEntity user = userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User not found."));
        if (user.getRole() == UserRole.ADMIN) {
            throw new ForbiddenException("ADMIN_STATUS_FORBIDDEN", "Administrator accounts cannot be modified here.");
        }
        UserStatus previous = user.getStatus();
        user.setStatus(status);
        UserEntity saved = userRepository.save(user);
        writeAudit(actor.userId(), "USER_STATUS_UPDATED", "USER", userId, Map.of(
            "previousStatus", previous.name(),
            "newStatus", status.name()
        ));
        outboxService.enqueue(
            "USER",
            userId,
            "USER_STATUS_UPDATED",
            outboxService.adminTopic(),
            userId.toString(),
            Map.of("userId", userId, "status", status.name())
        );
        return identityMapper.toSummary(saved);
    }

    @Transactional
    public ProviderProfileResponse updateProviderVerification(
        AuthenticatedUser actor,
        UUID providerId,
        VerificationStatus status,
        String reason
    ) {
        if (status != VerificationStatus.VERIFIED
            && status != VerificationStatus.REJECTED
            && status != VerificationStatus.SUSPENDED) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "INVALID_VERIFICATION_STATUS",
                "Verification status must be VERIFIED, REJECTED, or SUSPENDED."
            );
        }
        ProviderProfileEntity profile = providerProfileRepository.findById(providerId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Provider profile not found."));
        VerificationStatus previous = profile.getVerificationStatus();
        profile.setVerificationStatus(status);
        if (status != VerificationStatus.VERIFIED) {
            profile.setAvailabilityStatus(AvailabilityStatus.OFFLINE);
        }
        providerProfileRepository.save(profile);
        writeAudit(actor.userId(), "PROVIDER_VERIFICATION_UPDATED", "PROVIDER", providerId, Map.of(
            "previousStatus", previous.name(),
            "newStatus", status.name(),
            "reason", reason == null ? "" : reason
        ));
        outboxService.enqueue(
            "PROVIDER",
            providerId,
            "PROVIDER_VERIFICATION_UPDATED",
            outboxService.adminTopic(),
            providerId.toString(),
            Map.of(
                "providerId", providerId,
                "providerUserId", profile.getUserId(),
                "displayName", profile.getDisplayName(),
                "status", status.name(),
                "reason", reason == null ? "" : reason
            )
        );
        return providerService.getPublicProfile(providerId);
    }

    @Transactional(readOnly = true)
    public List<ServiceCategoryDto> listAllCategories() {
        return categoryRepository.findAllByOrderByNameAsc().stream()
            .map(providerMapper::toCategoryDto)
            .toList();
    }

    @Transactional
    public ServiceCategoryDto createCategory(AuthenticatedUser actor, CreateServiceCategoryRequest request) {
        String normalizedSlug = request.slug().trim().toLowerCase(Locale.ROOT);
        if (categoryRepository.existsBySlugIgnoreCase(normalizedSlug)) {
            throw new ConflictException("CATEGORY_SLUG_EXISTS", "A service category with this slug already exists.");
        }

        ServiceCategoryEntity category = new ServiceCategoryEntity();
        category.setSlug(normalizedSlug);
        category.setName(request.name().trim());
        category.setDescription(trimToNull(request.description()));
        category.setBasePriceHint(request.basePriceHint());
        category.setCurrency(request.currency() == null || request.currency().isBlank()
            ? "USD"
            : request.currency().trim().toUpperCase(Locale.ROOT));
        category.setActive(request.active() == null || request.active());

        ServiceCategoryEntity saved = categoryRepository.save(category);
        categoryService.evictActiveCategoriesCache();

        writeAudit(actor.userId(), "CATEGORY_CREATED", "CATEGORY", saved.getId(), Map.of(
            "slug", saved.getSlug(),
            "name", saved.getName(),
            "active", saved.isActive()
        ));
        outboxService.enqueue(
            "CATEGORY",
            saved.getId(),
            "CATEGORY_CREATED",
            outboxService.adminTopic(),
            saved.getId().toString(),
            Map.of("categoryId", saved.getId(), "slug", saved.getSlug(), "name", saved.getName())
        );

        return providerMapper.toCategoryDto(saved);
    }

    @Transactional
    public ServiceCategoryDto updateCategory(
        AuthenticatedUser actor,
        UUID categoryId,
        UpdateServiceCategoryRequest request
    ) {
        ServiceCategoryEntity category = categoryRepository.findById(categoryId)
            .orElseThrow(() -> new ResourceNotFoundException("CATEGORY_NOT_FOUND", "Service category not found."));

        if (request.name() != null && !request.name().isBlank()) {
            category.setName(request.name().trim());
        }
        if (request.description() != null) {
            category.setDescription(trimToNull(request.description()));
        }
        if (request.basePriceHint() != null) {
            category.setBasePriceHint(request.basePriceHint());
        }
        if (request.currency() != null && !request.currency().isBlank()) {
            category.setCurrency(request.currency().trim().toUpperCase(Locale.ROOT));
        }
        if (request.active() != null) {
            category.setActive(request.active());
        }

        ServiceCategoryEntity saved = categoryRepository.save(category);
        categoryService.evictActiveCategoriesCache();

        writeAudit(actor.userId(), "CATEGORY_UPDATED", "CATEGORY", saved.getId(), Map.of(
            "slug", saved.getSlug(),
            "name", saved.getName(),
            "active", saved.isActive()
        ));
        outboxService.enqueue(
            "CATEGORY",
            saved.getId(),
            "CATEGORY_UPDATED",
            outboxService.adminTopic(),
            saved.getId().toString(),
            Map.of("categoryId", saved.getId(), "slug", saved.getSlug(), "active", saved.isActive())
        );

        return providerMapper.toCategoryDto(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminAuditLogDto> listAuditLogs(int page, int size) {
        var pageable = pageRequest(page, size, "createdAt");
        return PageResponse.from(auditLogRepository.findAll(pageable).map(this::toAuditDto));
    }

    @Transactional(readOnly = true)
    public AdminStatsDto stats() {
        return new AdminStatsDto(
            userRepository.count(),
            userRepository.countByRole(UserRole.CUSTOMER),
            userRepository.countByRole(UserRole.PROVIDER),
            userRepository.countByRole(UserRole.ADMIN),
            providerProfileRepository.countByVerificationStatus(VerificationStatus.PENDING),
            providerProfileRepository.countByVerificationStatus(VerificationStatus.VERIFIED),
            bookingRepository.count()
        );
    }

    @Transactional(readOnly = true)
    public AdminAnalyticsOverviewDto analyticsOverview() {
        long totalUsers = userRepository.count();
        long customerCount = userRepository.countByRole(UserRole.CUSTOMER);
        long providerCount = userRepository.countByRole(UserRole.PROVIDER);
        long adminCount = userRepository.countByRole(UserRole.ADMIN);
        long pendingProviders = providerProfileRepository.countByVerificationStatus(VerificationStatus.PENDING);
        long verifiedProviders = providerProfileRepository.countByVerificationStatus(VerificationStatus.VERIFIED);
        long onlineVerifiedProviders = providerProfileRepository.countByAvailabilityStatusAndVerificationStatus(
            AvailabilityStatus.ONLINE,
            VerificationStatus.VERIFIED
        );

        Map<String, Long> bookingsByStatus = new LinkedHashMap<>();
        long totalBookings = 0L;
        for (BookingStatus status : BookingStatus.values()) {
            long count = bookingRepository.countByStatus(status);
            bookingsByStatus.put(status.name(), count);
            totalBookings += count;
        }

        long completed = bookingsByStatus.getOrDefault(BookingStatus.COMPLETED.name(), 0L);
        long cancelled = bookingsByStatus.getOrDefault(BookingStatus.CANCELLED.name(), 0L);
        double completionRatePercent = totalBookings == 0 ? 0.0 : Math.round((completed * 10000.0) / totalBookings) / 100.0;
        double cancellationRatePercent = totalBookings == 0 ? 0.0 : Math.round((cancelled * 10000.0) / totalBookings) / 100.0;

        long pendingOutbox = outboxEventRepository.countByStatus(OutboxEventStatus.PENDING)
            + outboxEventRepository.countByStatus(OutboxEventStatus.RETRY);
        long failedOutbox = outboxEventRepository.countByStatus(OutboxEventStatus.FAILED);

        return new AdminAnalyticsOverviewDto(
            totalUsers,
            customerCount,
            providerCount,
            adminCount,
            pendingProviders,
            verifiedProviders,
            onlineVerifiedProviders,
            totalBookings,
            bookingsByStatus,
            completionRatePercent,
            cancellationRatePercent,
            pendingOutbox,
            failedOutbox
        );
    }

    @Transactional(readOnly = true)
    public PageResponse<OutboxEventDto> listFailedOutboxEvents(int page, int size) {
        var pageable = pageRequest(page, size, "createdAt");
        return PageResponse.from(
            outboxEventRepository.findByStatusOrderByCreatedAtDesc(OutboxEventStatus.FAILED, pageable)
                .map(this::toOutboxDto)
        );
    }

    @Transactional
    public OutboxEventDto retryOutboxEvent(AuthenticatedUser actor, UUID eventId) {
        OutboxEventEntity event = outboxEventRepository.findById(eventId)
            .orElseThrow(() -> new ResourceNotFoundException("OUTBOX_EVENT_NOT_FOUND", "Outbox event not found."));
        if (event.getStatus() != OutboxEventStatus.FAILED) {
            throw new ConflictException(
                "OUTBOX_EVENT_NOT_FAILED",
                "Only FAILED outbox events can be manually requeued."
            );
        }

        event.setStatus(OutboxEventStatus.PENDING);
        event.setRetryCount(0);
        event.setNextRetryAt(Instant.now());
        event.setLastError(null);
        OutboxEventEntity saved = outboxEventRepository.save(event);

        writeAudit(actor.userId(), "OUTBOX_EVENT_RETRIED", "OUTBOX_EVENT", eventId, Map.of(
            "eventType", saved.getEventType(),
            "topic", saved.getTopic()
        ));

        return toOutboxDto(saved);
    }

    private void writeAudit(UUID actorUserId, String action, String targetType, UUID targetId, Map<String, Object> details) {
        AdminAuditLogEntity log = new AdminAuditLogEntity();
        log.setActorUserId(actorUserId);
        log.setAction(action);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        try {
            log.setDetails(objectMapper.writeValueAsString(details));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize admin audit details.", ex);
        }
        auditLogRepository.save(log);
    }

    private AdminAuditLogDto toAuditDto(AdminAuditLogEntity entity) {
        return new AdminAuditLogDto(
            entity.getId(),
            entity.getActorUserId(),
            entity.getAction(),
            entity.getTargetType(),
            entity.getTargetId(),
            entity.getDetails(),
            entity.getTraceId(),
            entity.getCreatedAt()
        );
    }

    private OutboxEventDto toOutboxDto(OutboxEventEntity entity) {
        return new OutboxEventDto(
            entity.getId(),
            entity.getAggregateType(),
            entity.getAggregateId(),
            entity.getEventType(),
            entity.getTopic(),
            entity.getPartitionKey(),
            entity.getStatus(),
            entity.getRetryCount(),
            entity.getNextRetryAt(),
            entity.getLastError(),
            entity.getPublishedAt(),
            entity.getCreatedAt()
        );
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static PageRequest pageRequest(int page, int size, String sortProperty) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        return PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, sortProperty));
    }
}
