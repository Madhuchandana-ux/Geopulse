package com.geopulse.booking.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.booking.dto.BookingResponse;
import com.geopulse.booking.dto.BookingStatusHistoryDto;
import com.geopulse.booking.dto.CreateBookingRequest;
import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.entity.BookingStatusHistoryEntity;
import com.geopulse.booking.entity.IdempotencyKeyEntity;
import com.geopulse.booking.mapper.BookingMapper;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.booking.repository.BookingStatusHistoryRepository;
import com.geopulse.booking.repository.IdempotencyKeyRepository;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.BusinessException;
import com.geopulse.common.outbox.OutboxService;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.identity.service.TokenHashUtil;
import com.geopulse.location.geo.GeoDistanceUtil;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingService {

    public record IdempotentBookingResult(BookingResponse booking, int responseStatus) {}

    private static final List<BookingStatus> ACTIVE_BOOKING_STATUSES = List.of(
        BookingStatus.REQUESTED,
        BookingStatus.ACCEPTED,
        BookingStatus.PROVIDER_EN_ROUTE,
        BookingStatus.IN_PROGRESS
    );

    private static final Set<BookingStatus> PROGRESS_TARGET_STATUSES = EnumSet.of(
        BookingStatus.PROVIDER_EN_ROUTE,
        BookingStatus.IN_PROGRESS,
        BookingStatus.COMPLETED
    );

    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final DateTimeFormatter REF_DATE_FORMAT =
        DateTimeFormatter.BASIC_ISO_DATE.withZone(ZoneOffset.UTC);
    private static final char[] REF_CHARS = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BookingRepository bookingRepository;
    private final BookingStatusHistoryRepository historyRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final UserRepository userRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderServiceRepository providerServiceRepository;
    private final ServiceCategoryRepository categoryRepository;
    private final BookingMapper bookingMapper;
    private final RateLimiterService rateLimiterService;
    private final ObjectMapper objectMapper;
    private final OutboxService outboxService;

    public BookingService(
        BookingRepository bookingRepository,
        BookingStatusHistoryRepository historyRepository,
        IdempotencyKeyRepository idempotencyKeyRepository,
        UserRepository userRepository,
        ProviderProfileRepository providerProfileRepository,
        ProviderServiceRepository providerServiceRepository,
        ServiceCategoryRepository categoryRepository,
        BookingMapper bookingMapper,
        RateLimiterService rateLimiterService,
        ObjectMapper objectMapper,
        OutboxService outboxService
    ) {
        this.bookingRepository = bookingRepository;
        this.historyRepository = historyRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.userRepository = userRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.providerServiceRepository = providerServiceRepository;
        this.categoryRepository = categoryRepository;
        this.bookingMapper = bookingMapper;
        this.rateLimiterService = rateLimiterService;
        this.objectMapper = objectMapper;
        this.outboxService = outboxService;
    }

    @Transactional
    public IdempotentBookingResult createBooking(
        UUID customerId,
        String idempotencyKey,
        String requestPath,
        CreateBookingRequest request
    ) {
        String normalizedKey = validateIdempotencyKey(idempotencyKey);
        rateLimiterService.checkLimit("booking-create", customerId.toString(), 20, Duration.ofMinutes(1));

        CreateBookingRequest canonicalRequest = new CreateBookingRequest(
            request.providerId(),
            request.categoryId(),
            request.serviceAddress().trim(),
            request.serviceLatitude(),
            request.serviceLongitude(),
            trimToNull(request.customerNotes()),
            request.scheduledAt()
        );
        String requestHash = hashRequest(canonicalRequest);

        Instant now = Instant.now();
        var existingIdem = idempotencyKeyRepository.findByUserIdAndRequestPathAndIdempotencyKey(
            customerId,
            requestPath,
            normalizedKey
        );
        if (existingIdem.isPresent()) {
            IdempotencyKeyEntity record = existingIdem.get();
            if (!record.isExpired(now)) {
                if (!record.getRequestHash().equals(requestHash)) {
                    throw new ConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency-Key was already used with a different booking payload."
                    );
                }
                return new IdempotentBookingResult(
                    deserializeBookingResponse(record.getResponseBody()),
                    record.getResponseStatus()
                );
            }
            idempotencyKeyRepository.delete(record);
            idempotencyKeyRepository.flush();
        }

        GeoDistanceUtil.validateCoordinates(canonicalRequest.serviceLatitude(), canonicalRequest.serviceLongitude());
        if (canonicalRequest.scheduledAt() != null && canonicalRequest.scheduledAt().isBefore(now.minusSeconds(60))) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "INVALID_SCHEDULED_TIME",
                "Scheduled time must not be in the past."
            );
        }

        UserEntity customer = userRepository.findById(customerId)
            .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "Customer account not found."));
        if (customer.getStatus() != UserStatus.ACTIVE) {
            throw new ForbiddenException("ACCOUNT_NOT_ACTIVE", "Customer account is not active.");
        }
        if (customer.getRole() != UserRole.CUSTOMER) {
            throw new ForbiddenException("CUSTOMER_ROLE_REQUIRED", "Only customer accounts can create bookings.");
        }

        ServiceCategoryEntity category = categoryRepository.findById(canonicalRequest.categoryId())
            .filter(ServiceCategoryEntity::isActive)
            .orElseThrow(() -> new ResourceNotFoundException("CATEGORY_NOT_FOUND", "Active service category not found."));

        ProviderProfileEntity provider = providerProfileRepository.findById(canonicalRequest.providerId())
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Provider not found."));
        if (provider.getUserId().equals(customerId)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "SELF_BOOKING_NOT_ALLOWED",
                "You cannot create a booking with your own provider profile."
            );
        }
        if (provider.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new ConflictException("PROVIDER_NOT_VERIFIED", "Provider is not verified for bookings.");
        }
        if (provider.getAvailabilityStatus() != AvailabilityStatus.ONLINE) {
            throw new ConflictException(
                "PROVIDER_UNAVAILABLE",
                "Provider is currently " + provider.getAvailabilityStatus() + " and unavailable for bookings."
            );
        }

        ProviderServiceEntity offeredService = providerServiceRepository
            .findByProviderIdAndCategoryIdAndActiveTrue(provider.getId(), category.getId())
            .orElseThrow(() -> new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PROVIDER_SERVICE_NOT_OFFERED",
                "Selected provider does not actively offer this service category."
            ));

        boolean duplicateExists = canonicalRequest.scheduledAt() == null
            ? bookingRepository.existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtIsNullAndStatusIn(
                customerId,
                provider.getId(),
                category.getId(),
                ACTIVE_BOOKING_STATUSES
            )
            : bookingRepository.existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtAndStatusIn(
                customerId,
                provider.getId(),
                category.getId(),
                canonicalRequest.scheduledAt(),
                ACTIVE_BOOKING_STATUSES
            );
        if (duplicateExists) {
            throw new ConflictException(
                "DUPLICATE_BOOKING",
                "An active booking already exists for this provider and service."
            );
        }

        BookingEntity booking = new BookingEntity();
        booking.setId(UUID.randomUUID());
        booking.setReferenceCode(generateReferenceCode(now));
        booking.setCustomerId(customerId);
        booking.setProviderId(provider.getId());
        booking.setCategoryId(category.getId());
        booking.setStatus(BookingStatus.REQUESTED);
        booking.setServiceAddress(canonicalRequest.serviceAddress());
        booking.setServiceLatitude(canonicalRequest.serviceLatitude());
        booking.setServiceLongitude(canonicalRequest.serviceLongitude());
        booking.setServiceGeohash(GeohashUtil.encode(canonicalRequest.serviceLatitude(), canonicalRequest.serviceLongitude(), 7));
        booking.setCustomerNotes(canonicalRequest.customerNotes());
        booking.setQuotedAmount(offeredService.getBaseRate());
        booking.setCurrency(offeredService.getCurrency());
        booking.setScheduledAt(canonicalRequest.scheduledAt());
        BookingEntity savedBooking = bookingRepository.save(booking);

        recordHistory(savedBooking.getId(), null, BookingStatus.REQUESTED, customerId, "Booking created");

        BookingResponse response = bookingMapper.toResponse(savedBooking, provider.getDisplayName(), category.getName());

        IdempotencyKeyEntity idemEntity = new IdempotencyKeyEntity();
        idemEntity.setUserId(customerId);
        idemEntity.setRequestPath(requestPath);
        idemEntity.setIdempotencyKey(normalizedKey);
        idemEntity.setRequestHash(requestHash);
        idemEntity.setResponseStatus(HttpStatus.CREATED.value());
        idemEntity.setResponseBody(serializeBookingResponse(response));
        idemEntity.setExpiresAt(now.plus(IDEMPOTENCY_TTL));
        idempotencyKeyRepository.save(idemEntity);
        enqueueBookingEvent(savedBooking, "BOOKING_CREATED");

        return new IdempotentBookingResult(response, HttpStatus.CREATED.value());
    }

    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> listBookings(
        AuthenticatedUser actor,
        BookingStatus status,
        int page,
        int size
    ) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize);

        Page<BookingEntity> bookingsPage;
        if (actor.role() == UserRole.CUSTOMER) {
            bookingsPage = status == null
                ? bookingRepository.findByCustomerIdOrderByCreatedAtDesc(actor.userId(), pageable)
                : bookingRepository.findByCustomerIdAndStatusOrderByCreatedAtDesc(actor.userId(), status, pageable);
        } else if (actor.role() == UserRole.PROVIDER) {
            ProviderProfileEntity provider = providerProfileRepository.findByUserId(actor.userId())
                .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_PROFILE_NOT_FOUND", "Provider profile not found."));
            bookingsPage = status == null
                ? bookingRepository.findByProviderIdOrderByCreatedAtDesc(provider.getId(), pageable)
                : bookingRepository.findByProviderIdAndStatusOrderByCreatedAtDesc(provider.getId(), status, pageable);
        } else {
            bookingsPage = status == null
                ? bookingRepository.findAllByOrderByCreatedAtDesc(pageable)
                : bookingRepository.findByStatusOrderByCreatedAtDesc(status, pageable);
        }

        return toPageResponse(bookingsPage);
    }

    @Transactional(readOnly = true)
    public BookingResponse getBooking(AuthenticatedUser actor, UUID bookingId) {
        BookingEntity booking = loadBooking(bookingId);
        authorizeParticipant(actor, booking);
        return enrichSingle(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingStatusHistoryDto> getBookingHistory(AuthenticatedUser actor, UUID bookingId) {
        BookingEntity booking = loadBooking(bookingId);
        authorizeParticipant(actor, booking);
        return historyRepository.findByBookingIdOrderByCreatedAtAsc(bookingId).stream()
            .map(bookingMapper::toHistoryDto)
            .toList();
    }

    @Transactional
    public BookingResponse acceptBooking(UUID providerUserId, UUID bookingId) {
        BookingEntity booking = loadBooking(bookingId);
        ProviderProfileEntity provider = authorizeAssignedProvider(providerUserId, booking);

        BookingStatus previous = booking.getStatus();
        if (!previous.canTransitionTo(BookingStatus.ACCEPTED)) {
            throw new ConflictException(
                "BOOKING_STATE_CONFLICT",
                "Booking cannot transition from " + previous + " to ACCEPTED."
            );
        }

        booking.setStatus(BookingStatus.ACCEPTED);
        booking.setAcceptedAt(Instant.now());
        BookingEntity saved = bookingRepository.save(booking);
        recordHistory(saved.getId(), previous, BookingStatus.ACCEPTED, providerUserId, "Booking accepted by provider");
        enqueueBookingEvent(saved, "BOOKING_ACCEPTED");
        return enrichSingle(saved, provider.getDisplayName());
    }

    @Transactional
    public BookingResponse rejectBooking(UUID providerUserId, UUID bookingId, String reason) {
        BookingEntity booking = loadBooking(bookingId);
        ProviderProfileEntity provider = authorizeAssignedProvider(providerUserId, booking);

        BookingStatus previous = booking.getStatus();
        if (!previous.canTransitionTo(BookingStatus.REJECTED)) {
            throw new ConflictException(
                "BOOKING_STATE_CONFLICT",
                "Booking cannot transition from " + previous + " to REJECTED."
            );
        }

        String normalizedReason = trimToNull(reason);
        booking.setStatus(BookingStatus.REJECTED);
        booking.setCancellationReason(normalizedReason);
        BookingEntity saved = bookingRepository.save(booking);
        recordHistory(
            saved.getId(),
            previous,
            BookingStatus.REJECTED,
            providerUserId,
            normalizedReason != null ? normalizedReason : "Booking rejected by provider"
        );
        enqueueBookingEvent(saved, "BOOKING_REJECTED");
        return enrichSingle(saved, provider.getDisplayName());
    }

    @Transactional
    public BookingResponse updateProgress(
        UUID providerUserId,
        UUID bookingId,
        BookingStatus targetStatus,
        String reason
    ) {
        BookingEntity booking = loadBooking(bookingId);
        ProviderProfileEntity provider = authorizeAssignedProvider(providerUserId, booking);

        BookingStatus previous = booking.getStatus();
        if (!PROGRESS_TARGET_STATUSES.contains(targetStatus) || !previous.canTransitionTo(targetStatus)) {
            throw new ConflictException(
                "BOOKING_STATE_CONFLICT",
                "Booking cannot transition from " + previous + " to " + targetStatus + "."
            );
        }

        Instant now = Instant.now();
        booking.setStatus(targetStatus);
        if (targetStatus == BookingStatus.IN_PROGRESS && booking.getStartedAt() == null) {
            booking.setStartedAt(now);
        } else if (targetStatus == BookingStatus.COMPLETED) {
            booking.setCompletedAt(now);
        }

        BookingEntity saved = bookingRepository.save(booking);
        String historyReason = trimToNull(reason);
        if (historyReason == null) {
            historyReason = "Status updated to " + targetStatus;
        }
        recordHistory(saved.getId(), previous, targetStatus, providerUserId, historyReason);
        enqueueBookingEvent(saved, "BOOKING_" + targetStatus.name());
        return enrichSingle(saved, provider.getDisplayName());
    }

    @Transactional
    public BookingResponse cancelBooking(AuthenticatedUser actor, UUID bookingId, String reason) {
        BookingEntity booking = loadBooking(bookingId);
        authorizeParticipant(actor, booking);

        BookingStatus previous = booking.getStatus();
        if (!previous.canTransitionTo(BookingStatus.CANCELLED)) {
            throw new ConflictException(
                "BOOKING_STATE_CONFLICT",
                "Booking cannot transition from " + previous + " to CANCELLED."
            );
        }

        if (previous == BookingStatus.REQUESTED && actor.role() == UserRole.PROVIDER) {
            throw new ForbiddenException(
                "PROVIDER_USE_REJECT",
                "Providers must reject a pending booking request rather than cancel it."
            );
        }

        String normalizedReason = trimToNull(reason);
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setCancelledAt(Instant.now());
        booking.setCancelledBy(actor.userId());
        booking.setCancellationReason(normalizedReason);
        BookingEntity saved = bookingRepository.save(booking);
        recordHistory(
            saved.getId(),
            previous,
            BookingStatus.CANCELLED,
            actor.userId(),
            normalizedReason != null ? normalizedReason : "Booking cancelled"
        );
        enqueueBookingEvent(saved, "BOOKING_CANCELLED");
        return enrichSingle(saved);
    }

    private BookingEntity loadBooking(UUID bookingId) {
        return bookingRepository.findById(bookingId)
            .orElseThrow(() -> new ResourceNotFoundException("BOOKING_NOT_FOUND", "Booking not found."));
    }

    private void authorizeParticipant(AuthenticatedUser actor, BookingEntity booking) {
        if (actor.role() == UserRole.ADMIN) {
            return;
        }
        if (actor.role() == UserRole.CUSTOMER && booking.getCustomerId().equals(actor.userId())) {
            return;
        }
        if (actor.role() == UserRole.PROVIDER) {
            ProviderProfileEntity provider = providerProfileRepository.findById(booking.getProviderId()).orElse(null);
            if (provider != null && provider.getUserId().equals(actor.userId())) {
                return;
            }
        }
        throw new ForbiddenException("BOOKING_ACCESS_DENIED", "You do not have permission to access this booking.");
    }

    private ProviderProfileEntity authorizeAssignedProvider(UUID providerUserId, BookingEntity booking) {
        ProviderProfileEntity provider = providerProfileRepository.findById(booking.getProviderId())
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Assigned provider not found."));
        if (!provider.getUserId().equals(providerUserId)) {
            throw new ForbiddenException(
                "BOOKING_PROVIDER_MISMATCH",
                "Only the assigned provider can modify this booking."
            );
        }
        return provider;
    }

    private void enqueueBookingEvent(BookingEntity booking, String eventType) {
        outboxService.enqueue(
            "BOOKING",
            booking.getId(),
            eventType,
            outboxService.bookingTopic(),
            booking.getId().toString(),
            Map.of(
                "bookingId", booking.getId(),
                "referenceCode", booking.getReferenceCode(),
                "status", booking.getStatus().name(),
                "customerId", booking.getCustomerId(),
                "providerId", booking.getProviderId()
            )
        );
    }

    private void recordHistory(
        UUID bookingId,
        BookingStatus fromStatus,
        BookingStatus toStatus,
        UUID changedByUserId,
        String reason
    ) {
        BookingStatusHistoryEntity history = new BookingStatusHistoryEntity();
        history.setBookingId(bookingId);
        history.setFromStatus(fromStatus);
        history.setToStatus(toStatus);
        history.setChangedByUserId(changedByUserId);
        history.setReason(reason);
        historyRepository.save(history);
    }

    private PageResponse<BookingResponse> toPageResponse(Page<BookingEntity> page) {
        List<BookingEntity> content = page.getContent();
        if (content.isEmpty()) {
            return PageResponse.from(page.map(b -> bookingMapper.toResponse(b, "Unknown", "Unknown")));
        }

        Set<UUID> providerIds = content.stream().map(BookingEntity::getProviderId).collect(Collectors.toSet());
        Set<UUID> categoryIds = content.stream().map(BookingEntity::getCategoryId).collect(Collectors.toSet());

        Map<UUID, String> providerNames = providerProfileRepository.findAllById(providerIds).stream()
            .collect(Collectors.toMap(ProviderProfileEntity::getId, ProviderProfileEntity::getDisplayName, (a, b) -> a));
        Map<UUID, String> categoryNames = categoryRepository.findAllById(categoryIds).stream()
            .collect(Collectors.toMap(ServiceCategoryEntity::getId, ServiceCategoryEntity::getName, (a, b) -> a));

        Page<BookingResponse> mapped = page.map(b -> bookingMapper.toResponse(
            b,
            providerNames.getOrDefault(b.getProviderId(), "Unknown"),
            categoryNames.getOrDefault(b.getCategoryId(), "Unknown")
        ));
        return PageResponse.from(mapped);
    }

    private BookingResponse enrichSingle(BookingEntity booking) {
        String providerName = providerProfileRepository.findById(booking.getProviderId())
            .map(ProviderProfileEntity::getDisplayName)
            .orElse("Unknown");
        return enrichSingle(booking, providerName);
    }

    private BookingResponse enrichSingle(BookingEntity booking, String providerName) {
        String categoryName = categoryRepository.findById(booking.getCategoryId())
            .map(ServiceCategoryEntity::getName)
            .orElse("Unknown");
        return bookingMapper.toResponse(booking, providerName, categoryName);
    }

    private String validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "IDEMPOTENCY_KEY_REQUIRED",
                "Idempotency-Key header must not be blank."
            );
        }
        String trimmed = idempotencyKey.trim();
        if (trimmed.length() > 128) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "IDEMPOTENCY_KEY_INVALID",
                "Idempotency-Key must not exceed 128 characters."
            );
        }
        return trimmed;
    }

    private String hashRequest(CreateBookingRequest request) {
        try {
            return TokenHashUtil.sha256Hex(objectMapper.writeValueAsString(request));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize booking request for idempotency hashing.", ex);
        }
    }

    private String serializeBookingResponse(BookingResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize booking response for idempotency storage.", ex);
        }
    }

    private BookingResponse deserializeBookingResponse(String json) {
        try {
            return objectMapper.readValue(json, BookingResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize stored idempotency response.", ex);
        }
    }

    private static String generateReferenceCode(Instant now) {
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            suffix.append(REF_CHARS[SECURE_RANDOM.nextInt(REF_CHARS.length)]);
        }
        return "GP-" + REF_DATE_FORMAT.format(now) + "-" + suffix;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
