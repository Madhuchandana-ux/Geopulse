package com.geopulse.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final String BOOKINGS_PATH = "/api/v1/bookings";

    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private BookingStatusHistoryRepository historyRepository;
    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ProviderProfileRepository providerProfileRepository;
    @Mock
    private ProviderServiceRepository providerServiceRepository;
    @Mock
    private ServiceCategoryRepository categoryRepository;
    @Mock
    private RateLimiterService rateLimiterService;
    @Mock
    private OutboxService outboxService;

    private ObjectMapper objectMapper;
    private BookingService bookingService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        lenient().when(outboxService.bookingTopic()).thenReturn("geopulse.booking.events");
        bookingService = new BookingService(
            bookingRepository,
            historyRepository,
            idempotencyKeyRepository,
            userRepository,
            providerProfileRepository,
            providerServiceRepository,
            categoryRepository,
            new BookingMapper(),
            rateLimiterService,
            objectMapper,
            outboxService
        );
    }

    @Test
    void createBookingShouldPersistBookingHistoryAndIdempotencyKey() {
        UUID customerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        when(idempotencyKeyRepository.findByUserIdAndRequestPathAndIdempotencyKey(customerId, BOOKINGS_PATH, "idem-1"))
            .thenReturn(Optional.empty());
        when(userRepository.findById(customerId)).thenReturn(Optional.of(activeCustomer(customerId)));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Electrical")));
        when(providerProfileRepository.findById(providerId))
            .thenReturn(Optional.of(providerProfile(providerId, providerUserId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE)));
        when(providerServiceRepository.findByProviderIdAndCategoryIdAndActiveTrue(providerId, categoryId))
            .thenReturn(Optional.of(providerService(providerId, categoryId, "350.00", "INR")));
        when(bookingRepository.existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtIsNullAndStatusIn(any(), any(), any(), any()))
            .thenReturn(false);
        when(bookingRepository.save(any(BookingEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateBookingRequest request = new CreateBookingRequest(
            providerId,
            categoryId,
            "12 MG Road, Bengaluru",
            12.9716,
            77.5946,
            "Main breaker tripping",
            null
        );

        var result = bookingService.createBooking(customerId, "idem-1", BOOKINGS_PATH, request);

        assertThat(result.responseStatus()).isEqualTo(201);
        BookingResponse booking = result.booking();
        assertThat(booking.status()).isEqualTo(BookingStatus.REQUESTED);
        assertThat(booking.quotedAmount()).isEqualByComparingTo("350.00");
        assertThat(booking.currency()).isEqualTo("INR");
        assertThat(booking.providerDisplayName()).isEqualTo("QuickFix Electricals");
        assertThat(booking.categoryName()).isEqualTo("Electrical");
        assertThat(booking.referenceCode()).startsWith("GP-");
        assertThat(booking.serviceGeohash()).hasSize(7);

        ArgumentCaptor<BookingStatusHistoryEntity> historyCaptor = ArgumentCaptor.forClass(BookingStatusHistoryEntity.class);
        verify(historyRepository).save(historyCaptor.capture());
        assertThat(historyCaptor.getValue().getFromStatus()).isNull();
        assertThat(historyCaptor.getValue().getToStatus()).isEqualTo(BookingStatus.REQUESTED);
        assertThat(historyCaptor.getValue().getChangedByUserId()).isEqualTo(customerId);

        verify(idempotencyKeyRepository).save(any(IdempotencyKeyEntity.class));
    }

    @Test
    void createBookingShouldReplayIdenticalIdempotencyRequestAndRejectMismatchedPayload() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        CreateBookingRequest originalRequest = new CreateBookingRequest(
            providerId,
            categoryId,
            "12 MG Road, Bengaluru",
            12.9716,
            77.5946,
            null,
            null
        );

        BookingResponse storedResponse = new BookingResponse(
            bookingId,
            "GP-20261207-ABC123",
            customerId,
            providerId,
            "QuickFix Electricals",
            categoryId,
            "Electrical",
            BookingStatus.REQUESTED,
            "12 MG Road, Bengaluru",
            12.9716,
            77.5946,
            "tdr1y9t",
            null,
            new BigDecimal("350.00"),
            "INR",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            0L,
            Instant.now(),
            Instant.now()
        );

        // First simulate initial creation to capture exact requestHash used by service
        when(idempotencyKeyRepository.findByUserIdAndRequestPathAndIdempotencyKey(customerId, BOOKINGS_PATH, "idem-replay"))
            .thenReturn(Optional.empty());
        when(userRepository.findById(customerId)).thenReturn(Optional.of(activeCustomer(customerId)));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Electrical")));
        when(providerProfileRepository.findById(providerId))
            .thenReturn(Optional.of(providerProfile(providerId, UUID.randomUUID(), VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE)));
        when(providerServiceRepository.findByProviderIdAndCategoryIdAndActiveTrue(providerId, categoryId))
            .thenReturn(Optional.of(providerService(providerId, categoryId, "350.00", "INR")));
        when(bookingRepository.existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtIsNullAndStatusIn(any(), any(), any(), any()))
            .thenReturn(false);
        when(bookingRepository.save(any(BookingEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        bookingService.createBooking(customerId, "idem-replay", BOOKINGS_PATH, originalRequest);

        ArgumentCaptor<IdempotencyKeyEntity> idemCaptor = ArgumentCaptor.forClass(IdempotencyKeyEntity.class);
        verify(idempotencyKeyRepository).save(idemCaptor.capture());
        IdempotencyKeyEntity savedIdem = idemCaptor.getValue();
        savedIdem.setResponseBody(objectMapper.writeValueAsString(storedResponse));

        when(idempotencyKeyRepository.findByUserIdAndRequestPathAndIdempotencyKey(customerId, BOOKINGS_PATH, "idem-replay"))
            .thenReturn(Optional.of(savedIdem));

        var replayed = bookingService.createBooking(customerId, "idem-replay", BOOKINGS_PATH, originalRequest);
        assertThat(replayed.responseStatus()).isEqualTo(201);
        assertThat(replayed.booking().id()).isEqualTo(bookingId);

        CreateBookingRequest differentPayload = new CreateBookingRequest(
            providerId,
            categoryId,
            "99 Residency Road, Bengaluru",
            12.9716,
            77.5946,
            null,
            null
        );
        assertThatThrownBy(() -> bookingService.createBooking(customerId, "idem-replay", BOOKINGS_PATH, differentPayload))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("different booking payload");
    }

    @Test
    void createBookingShouldRejectUnverifiedUnavailableDuplicateAndPastScheduledRequests() {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        CreateBookingRequest pastRequest = new CreateBookingRequest(
            providerId,
            categoryId,
            "12 MG Road",
            12.9716,
            77.5946,
            null,
            Instant.now().minusSeconds(3600)
        );
        assertThatThrownBy(() -> bookingService.createBooking(customerId, "k-past", BOOKINGS_PATH, pastRequest))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("past");

        CreateBookingRequest request = new CreateBookingRequest(
            providerId,
            categoryId,
            "12 MG Road",
            12.9716,
            77.5946,
            null,
            null
        );

        when(userRepository.findById(customerId)).thenReturn(Optional.of(activeCustomer(customerId)));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Electrical")));

        when(providerProfileRepository.findById(providerId))
            .thenReturn(Optional.of(providerProfile(providerId, UUID.randomUUID(), VerificationStatus.PENDING, AvailabilityStatus.OFFLINE)));
        assertThatThrownBy(() -> bookingService.createBooking(customerId, "k-unverified", BOOKINGS_PATH, request))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("not verified");

        when(providerProfileRepository.findById(providerId))
            .thenReturn(Optional.of(providerProfile(providerId, UUID.randomUUID(), VerificationStatus.VERIFIED, AvailabilityStatus.OFFLINE)));
        assertThatThrownBy(() -> bookingService.createBooking(customerId, "k-offline", BOOKINGS_PATH, request))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("unavailable");

        when(providerProfileRepository.findById(providerId))
            .thenReturn(Optional.of(providerProfile(providerId, UUID.randomUUID(), VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE)));
        when(providerServiceRepository.findByProviderIdAndCategoryIdAndActiveTrue(providerId, categoryId))
            .thenReturn(Optional.of(providerService(providerId, categoryId, "350.00", "INR")));
        when(bookingRepository.existsByCustomerIdAndProviderIdAndCategoryIdAndScheduledAtIsNullAndStatusIn(any(), any(), any(), any()))
            .thenReturn(true);
        assertThatThrownBy(() -> bookingService.createBooking(customerId, "k-dup", BOOKINGS_PATH, request))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("already exists");
    }

    @Test
    void providerAcceptProgressAndRejectShouldEnforceStateMachineAndOwnership() {
        UUID customerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID otherProviderUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        BookingEntity booking = booking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED);
        ProviderProfileEntity provider = providerProfile(providerId, providerUserId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE);

        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Electrical")));
        when(bookingRepository.save(any(BookingEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> bookingService.acceptBooking(otherProviderUserId, bookingId))
            .isInstanceOf(ForbiddenException.class);

        BookingResponse accepted = bookingService.acceptBooking(providerUserId, bookingId);
        assertThat(accepted.status()).isEqualTo(BookingStatus.ACCEPTED);
        assertThat(accepted.acceptedAt()).isNotNull();

        assertThatThrownBy(() -> bookingService.rejectBooking(providerUserId, bookingId, "Too far"))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("cannot transition");

        assertThatThrownBy(() -> bookingService.updateProgress(providerUserId, bookingId, BookingStatus.COMPLETED, null))
            .isInstanceOf(ConflictException.class);

        BookingResponse inProgress = bookingService.updateProgress(providerUserId, bookingId, BookingStatus.IN_PROGRESS, "Work started");
        assertThat(inProgress.status()).isEqualTo(BookingStatus.IN_PROGRESS);
        assertThat(inProgress.startedAt()).isNotNull();

        BookingResponse completed = bookingService.updateProgress(providerUserId, bookingId, BookingStatus.COMPLETED, "Job done");
        assertThat(completed.status()).isEqualTo(BookingStatus.COMPLETED);
        assertThat(completed.completedAt()).isNotNull();

        assertThatThrownBy(() -> bookingService.cancelBooking(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER),
            bookingId,
            "Changed mind"
        ))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("cannot transition");
    }

    @Test
    void customerAndProviderAccessAndCancellationRulesShouldBeEnforced() {
        UUID customerId = UUID.randomUUID();
        UUID unrelatedCustomerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        BookingEntity booking = booking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED);
        ProviderProfileEntity provider = providerProfile(providerId, providerUserId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE);

        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.of(activeCategory(categoryId, "Electrical")));
        when(bookingRepository.save(any(BookingEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> bookingService.getBooking(
            new AuthenticatedUser(unrelatedCustomerId, "other@example.com", UserRole.CUSTOMER),
            bookingId
        )).isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> bookingService.cancelBooking(
            new AuthenticatedUser(providerUserId, "pro@example.com", UserRole.PROVIDER),
            bookingId,
            "Cannot cancel pending as provider"
        )).isInstanceOf(ForbiddenException.class);

        BookingResponse cancelled = bookingService.cancelBooking(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER),
            bookingId,
            "Found someone earlier"
        );
        assertThat(cancelled.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(cancelled.cancelledBy()).isEqualTo(customerId);
        assertThat(cancelled.cancellationReason()).isEqualTo("Found someone earlier");
    }

    @Test
    void listingAndMissingBookingAndHistoryShouldBehaveCorrectly() {
        UUID customerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        BookingEntity booking = booking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED);
        ProviderProfileEntity provider = providerProfile(providerId, providerUserId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE);

        when(bookingRepository.findByCustomerIdOrderByCreatedAtDesc(any(), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(booking)));
        when(providerProfileRepository.findAllById(any())).thenReturn(List.of(provider));
        when(categoryRepository.findAllById(any())).thenReturn(List.of(activeCategory(categoryId, "Electrical")));

        var customerPage = bookingService.listBookings(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER),
            null,
            0,
            20
        );
        assertThat(customerPage.items()).hasSize(1);
        assertThat(customerPage.items().get(0).providerDisplayName()).isEqualTo("QuickFix Electricals");

        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
        BookingStatusHistoryEntity h1 = new BookingStatusHistoryEntity();
        h1.setId(UUID.randomUUID());
        h1.setBookingId(bookingId);
        h1.setToStatus(BookingStatus.REQUESTED);
        h1.setChangedByUserId(customerId);
        when(historyRepository.findByBookingIdOrderByCreatedAtAsc(bookingId)).thenReturn(List.of(h1));

        List<BookingStatusHistoryDto> history = bookingService.getBookingHistory(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER),
            bookingId
        );
        assertThat(history).hasSize(1);
        assertThat(history.get(0).toStatus()).isEqualTo(BookingStatus.REQUESTED);

        UUID missingId = UUID.randomUUID();
        when(bookingRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> bookingService.getBooking(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER),
            missingId
        )).isInstanceOf(ResourceNotFoundException.class);
        verify(historyRepository, never()).findByBookingIdOrderByCreatedAtAsc(missingId);
    }

    private static UserEntity activeCustomer(UUID id) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setEmail("cust@example.com");
        user.setFullName("Asha Verma");
        user.setRole(UserRole.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }

    private static ServiceCategoryEntity activeCategory(UUID id, String name) {
        ServiceCategoryEntity cat = new ServiceCategoryEntity();
        cat.setId(id);
        cat.setSlug(name.toLowerCase());
        cat.setName(name);
        cat.setActive(true);
        return cat;
    }

    private static ProviderProfileEntity providerProfile(
        UUID providerId,
        UUID userId,
        VerificationStatus verification,
        AvailabilityStatus availability
    ) {
        ProviderProfileEntity p = new ProviderProfileEntity();
        p.setId(providerId);
        p.setUserId(userId);
        p.setDisplayName("QuickFix Electricals");
        p.setVerificationStatus(verification);
        p.setAvailabilityStatus(availability);
        p.setServiceRadiusKm(BigDecimal.TEN);
        return p;
    }

    private static ProviderServiceEntity providerService(UUID providerId, UUID categoryId, String rate, String currency) {
        ProviderServiceEntity s = new ProviderServiceEntity();
        s.setId(UUID.randomUUID());
        s.setProviderId(providerId);
        s.setCategoryId(categoryId);
        s.setBaseRate(new BigDecimal(rate));
        s.setCurrency(currency);
        s.setActive(true);
        return s;
    }

    private static BookingEntity booking(
        UUID id,
        UUID customerId,
        UUID providerId,
        UUID categoryId,
        BookingStatus status
    ) {
        BookingEntity b = new BookingEntity();
        b.setId(id);
        b.setReferenceCode("GP-20261207-TEST01");
        b.setCustomerId(customerId);
        b.setProviderId(providerId);
        b.setCategoryId(categoryId);
        b.setStatus(status);
        b.setServiceAddress("12 MG Road, Bengaluru");
        b.setServiceLatitude(12.9716);
        b.setServiceLongitude(77.5946);
        b.setServiceGeohash("tdr1y9t");
        b.setQuotedAmount(new BigDecimal("350.00"));
        b.setCurrency("INR");
        return b;
    }
}
