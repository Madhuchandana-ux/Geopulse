package com.geopulse.location.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.BusinessException;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.location.dto.TrackingLocationEvent;
import com.geopulse.location.dto.UpdateLocationRequest;
import com.geopulse.location.entity.ProviderLocationHistoryEntity;
import com.geopulse.location.repository.ProviderLocationHistoryRepository;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.service.ProviderHotGeoCache;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;

@ExtendWith(MockitoExtension.class)
class LocationTrackingServiceTest {

    @Mock
    private ProviderProfileRepository providerProfileRepository;
    @Mock
    private ProviderServiceRepository providerServiceRepository;
    @Mock
    private ProviderLocationHistoryRepository locationHistoryRepository;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private ProviderHotGeoCache hotGeoCache;
    @Mock
    private RateLimiterService rateLimiterService;
    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private LocationTrackingService trackingService;

    @BeforeEach
    void setUp() {
        GeoPulseProperties props = new GeoPulseProperties(
            new GeoPulseProperties.Cors(List.of("http://localhost:5173")),
            new GeoPulseProperties.Security(
                new GeoPulseProperties.Security.Jwt("0123456789abcdef0123456789abcdef0123456789abcdef", 900, 604800),
                new GeoPulseProperties.Security.Cookie(false, "Lax")
            ),
            new GeoPulseProperties.Discovery(300, 5.0, 25.0),
            new GeoPulseProperties.Location(15, 50.0, 300),
            new GeoPulseProperties.Outbox(1000, 50, 5),
            new GeoPulseProperties.Kafka(new GeoPulseProperties.Kafka.Topics("b", "p", "l", "a"))
        );
        trackingService = new LocationTrackingService(
            providerProfileRepository,
            providerServiceRepository,
            locationHistoryRepository,
            bookingRepository,
            hotGeoCache,
            rateLimiterService,
            props,
            messagingTemplate
        );
    }

    @Test
    void updateLocationShouldUpdateRedisPersistCheckpointAndBroadcastToTrackableBooking() {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        ProviderProfileEntity provider = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.ONLINE);
        ProviderServiceEntity service = new ProviderServiceEntity();
        service.setProviderId(providerId);
        service.setCategoryId(categoryId);
        service.setActive(true);

        BookingEntity activeBooking = booking(bookingId, UUID.randomUUID(), providerId, BookingStatus.PROVIDER_EN_ROUTE);

        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(provider));
        when(hotGeoCache.getHotLocation(providerId)).thenReturn(Optional.empty());
        when(bookingRepository.findByProviderIdAndStatusIn(eq(providerId), anyCollection()))
            .thenReturn(List.of(activeBooking));
        when(providerServiceRepository.findAllByProviderIdAndActiveTrue(providerId))
            .thenReturn(List.of(service));
        when(hotGeoCache.updateHotLocationIfNewer(eq(providerId), any(), anyDouble(), anyDouble(), anyString(), any()))
            .thenReturn(true);

        Instant recordedAt = Instant.now().minusSeconds(2);
        var response = trackingService.updateProviderLocation(
            providerUserId,
            new UpdateLocationRequest(12.9716, 77.5946, 10.0, 90.0f, 25.0f, recordedAt, null)
        );

        assertThat(response.providerId()).isEqualTo(providerId);
        assertThat(response.geohash()).hasSize(7);
        assertThat(response.checkpointPersisted()).isTrue();
        assertThat(response.broadcastBookingIds()).containsExactly(bookingId);

        verify(hotGeoCache).updateHotLocationIfNewer(eq(providerId), eq(List.of(categoryId)), eq(12.9716), eq(77.5946), anyString(), eq(recordedAt));
        verify(providerProfileRepository).save(provider);
        verify(locationHistoryRepository).save(any(ProviderLocationHistoryEntity.class));

        ArgumentCaptor<TrackingLocationEvent> eventCaptor = ArgumentCaptor.forClass(TrackingLocationEvent.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/bookings/" + bookingId + "/tracking"), eventCaptor.capture());
        assertThat(eventCaptor.getValue().providerId()).isEqualTo(providerId);
        assertThat(eventCaptor.getValue().latitude()).isEqualTo(12.9716);
        assertThat(eventCaptor.getValue().longitude()).isEqualTo(77.5946);
        assertThat(eventCaptor.getValue().recordedAt()).isEqualTo(recordedAt);
    }

    @Test
    void updateLocationShouldThrottlePostgresCheckpointForMinorFrequentPings() {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        ProviderProfileEntity provider = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.ONLINE);
        Instant recent = Instant.now().minusSeconds(3);
        provider.setActiveLatitude(12.9716);
        provider.setActiveLongitude(77.5946);
        provider.setActiveGeohash("tdr1y9t");
        provider.setLocationUpdatedAt(recent);

        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(provider));
        when(hotGeoCache.getHotLocation(providerId)).thenReturn(Optional.empty());
        when(bookingRepository.findByProviderIdAndStatusIn(eq(providerId), anyCollection())).thenReturn(List.of());
        when(providerServiceRepository.findAllByProviderIdAndActiveTrue(providerId)).thenReturn(List.of());

        var response = trackingService.updateProviderLocation(
            providerUserId,
            new UpdateLocationRequest(12.97165, 77.59465, 8.0, null, null, Instant.now(), null)
        );

        assertThat(response.checkpointPersisted()).isFalse();
        verify(hotGeoCache).updateHotLocationIfNewer(eq(providerId), any(), anyDouble(), anyDouble(), anyString(), any());
        verify(providerProfileRepository, never()).save(any());
        verify(locationHistoryRepository, never()).save(any());
    }

    @Test
    void updateLocationShouldRejectOlderThanCheckpointWhenRedisColdAndSkipBroadcastIfLostConcurrencyRace() {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        ProviderProfileEntity online = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.ONLINE);
        Instant checkpointTime = Instant.now().minusSeconds(5);
        online.setLocationUpdatedAt(checkpointTime);
        online.setActiveLatitude(12.9716);
        online.setActiveLongitude(77.5946);

        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(online));
        when(hotGeoCache.getHotLocation(providerId)).thenReturn(Optional.empty());

        // Older than DB checkpoint even when Redis is cold
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId,
            new UpdateLocationRequest(12.9720, 77.5950, null, null, null, checkpointTime.minusSeconds(20), null)
        ))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("checkpointed");

        // Concurrent race: another thread updated Redis with a newer timestamp before afterCommit ran
        when(bookingRepository.findByProviderIdAndStatusIn(eq(providerId), anyCollection()))
            .thenReturn(List.of(booking(bookingId, UUID.randomUUID(), providerId, BookingStatus.IN_PROGRESS)));
        when(providerServiceRepository.findAllByProviderIdAndActiveTrue(providerId)).thenReturn(List.of());
        when(hotGeoCache.updateHotLocationIfNewer(eq(providerId), any(), anyDouble(), anyDouble(), anyString(), any()))
            .thenReturn(false);

        trackingService.updateProviderLocation(
            providerUserId,
            new UpdateLocationRequest(12.9730, 77.5960, null, null, null, Instant.now(), null)
        );
        verify(messagingTemplate, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void updateLocationShouldRejectInvalidCoordinatesStaleTimestampsAndUnavailableProviders() {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();

        // Unreasonable (0.0, 0.0) and out-of-range coordinates
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(0.0, 0.0, null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(91.0, 77.5946, null, null, null, null, null)))
            .isInstanceOf(IllegalArgumentException.class);

        // Stale recordedAt > staleLocationSeconds (300s)
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, Instant.now().minusSeconds(600), null)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("stale");

        // Future recordedAt
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, Instant.now().plusSeconds(300), null)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("future");

        // Unverified / Offline provider
        ProviderProfileEntity unverified = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.OFFLINE);
        unverified.setVerificationStatus(VerificationStatus.PENDING);
        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(unverified));
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, null, null)))
            .isInstanceOf(ForbiddenException.class);

        ProviderProfileEntity offline = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.OFFLINE);
        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(offline));
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, null, null)))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("ONLINE or BUSY");

        // Older than newer Redis location
        ProviderProfileEntity online = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.ONLINE);
        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(online));
        Instant newer = Instant.now();
        when(hotGeoCache.getHotLocation(providerId))
            .thenReturn(Optional.of(new ProviderHotGeoCache.HotLocation(12.9716, 77.5946, "tdr1y9t", newer)));
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9720, 77.5950, null, null, null, newer.minusSeconds(30), null)))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("older");
    }

    @Test
    void updateLocationWithExplicitBookingShouldEnforceOwnershipAndTrackableStatus() {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID otherProviderId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        ProviderProfileEntity online = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.BUSY);
        when(providerProfileRepository.findByUserId(providerUserId)).thenReturn(Optional.of(online));
        when(hotGeoCache.getHotLocation(providerId)).thenReturn(Optional.empty());

        when(bookingRepository.findById(bookingId))
            .thenReturn(Optional.of(booking(bookingId, UUID.randomUUID(), otherProviderId, BookingStatus.IN_PROGRESS)));
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, null, bookingId)))
            .isInstanceOf(ForbiddenException.class);

        when(bookingRepository.findById(bookingId))
            .thenReturn(Optional.of(booking(bookingId, UUID.randomUUID(), providerId, BookingStatus.COMPLETED)));
        assertThatThrownBy(() -> trackingService.updateProviderLocation(
            providerUserId, new UpdateLocationRequest(12.9716, 77.5946, null, null, null, null, bookingId)))
            .isInstanceOf(ConflictException.class)
            .hasMessageContaining("disabled");
    }

    @Test
    void authorizeTrackingSubscriptionShouldAllowParticipantsAndDenyUnauthorizedOrClosedBookings() {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID otherProviderUserId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        String topic = LocationTrackingService.trackingDestination(bookingId);
        BookingEntity activeBooking = booking(bookingId, customerId, providerId, BookingStatus.IN_PROGRESS);
        ProviderProfileEntity provider = verifiedOnlineProvider(providerId, providerUserId, AvailabilityStatus.BUSY);

        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(activeBooking));
        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));

        assertThatNoException().isThrownBy(() -> trackingService.authorizeTrackingSubscription(
            new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER), topic));
        assertThatNoException().isThrownBy(() -> trackingService.authorizeTrackingSubscription(
            new AuthenticatedUser(providerUserId, "pro@example.com", UserRole.PROVIDER), topic));
        assertThatNoException().isThrownBy(() -> trackingService.authorizeTrackingSubscription(
            new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN), topic));

        assertThatThrownBy(() -> trackingService.authorizeTrackingSubscription(
            new AuthenticatedUser(otherCustomerId, "other@example.com", UserRole.CUSTOMER), topic))
            .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> trackingService.authorizeTrackingSubscription(
            new AuthenticatedUser(otherProviderUserId, "otherpro@example.com", UserRole.PROVIDER), topic))
            .isInstanceOf(AccessDeniedException.class);

        for (BookingStatus nonTrackable : List.of(
            BookingStatus.REQUESTED, BookingStatus.COMPLETED, BookingStatus.CANCELLED, BookingStatus.REJECTED, BookingStatus.EXPIRED
        )) {
            when(bookingRepository.findById(bookingId))
                .thenReturn(Optional.of(booking(bookingId, customerId, providerId, nonTrackable)));
            assertThatThrownBy(() -> trackingService.authorizeTrackingSubscription(
                new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER), topic))
                .isInstanceOf(AccessDeniedException.class);
        }
    }

    private static ProviderProfileEntity verifiedOnlineProvider(
        UUID providerId,
        UUID userId,
        AvailabilityStatus availability
    ) {
        ProviderProfileEntity p = new ProviderProfileEntity();
        p.setId(providerId);
        p.setUserId(userId);
        p.setDisplayName("QuickFix Electricals");
        p.setVerificationStatus(VerificationStatus.VERIFIED);
        p.setAvailabilityStatus(availability);
        p.setServiceRadiusKm(BigDecimal.TEN);
        return p;
    }

    private static BookingEntity booking(UUID id, UUID customerId, UUID providerId, BookingStatus status) {
        BookingEntity b = new BookingEntity();
        b.setId(id);
        b.setCustomerId(customerId);
        b.setProviderId(providerId);
        b.setCategoryId(UUID.randomUUID());
        b.setStatus(status);
        return b;
    }
}
