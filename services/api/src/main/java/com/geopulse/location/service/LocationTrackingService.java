package com.geopulse.location.service;

import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.BusinessException;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.location.dto.LocationUpdateResponse;
import com.geopulse.location.dto.TrackingLocationEvent;
import com.geopulse.location.dto.UpdateLocationRequest;
import com.geopulse.location.entity.ProviderLocationHistoryEntity;
import com.geopulse.location.geo.GeoDistanceUtil;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.location.repository.ProviderLocationHistoryRepository;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.service.ProviderHotGeoCache;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class LocationTrackingService {

    public static final String TRACKING_TOPIC_PREFIX = "/topic/bookings/";
    public static final String TRACKING_TOPIC_SUFFIX = "/tracking";

    private static final Pattern SLASH_TRACKING_PATTERN =
        Pattern.compile("^/topic/bookings/([0-9a-fA-F\\-]{36})/tracking$");
    private static final Pattern DOT_TRACKING_PATTERN =
        Pattern.compile("^/topic/bookings\\.([0-9a-fA-F\\-]{36})\\.tracking$");

    private static final List<BookingStatus> TRACKABLE_STATUSES = List.of(
        BookingStatus.ACCEPTED,
        BookingStatus.PROVIDER_EN_ROUTE,
        BookingStatus.IN_PROGRESS
    );

    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderServiceRepository providerServiceRepository;
    private final ProviderLocationHistoryRepository locationHistoryRepository;
    private final BookingRepository bookingRepository;
    private final ProviderHotGeoCache hotGeoCache;
    private final RateLimiterService rateLimiterService;
    private final GeoPulseProperties properties;
    private final SimpMessagingTemplate messagingTemplate;

    public LocationTrackingService(
        ProviderProfileRepository providerProfileRepository,
        ProviderServiceRepository providerServiceRepository,
        ProviderLocationHistoryRepository locationHistoryRepository,
        BookingRepository bookingRepository,
        ProviderHotGeoCache hotGeoCache,
        RateLimiterService rateLimiterService,
        GeoPulseProperties properties,
        SimpMessagingTemplate messagingTemplate
    ) {
        this.providerProfileRepository = providerProfileRepository;
        this.providerServiceRepository = providerServiceRepository;
        this.locationHistoryRepository = locationHistoryRepository;
        this.bookingRepository = bookingRepository;
        this.hotGeoCache = hotGeoCache;
        this.rateLimiterService = rateLimiterService;
        this.properties = properties;
        this.messagingTemplate = messagingTemplate;
    }

    public static String trackingDestination(UUID bookingId) {
        return TRACKING_TOPIC_PREFIX + bookingId + TRACKING_TOPIC_SUFFIX;
    }

    public static Optional<UUID> parseTrackingBookingId(String destination) {
        if (destination == null || destination.isBlank()) {
            return Optional.empty();
        }
        Matcher slashMatcher = SLASH_TRACKING_PATTERN.matcher(destination);
        if (slashMatcher.matches()) {
            return Optional.of(UUID.fromString(slashMatcher.group(1)));
        }
        Matcher dotMatcher = DOT_TRACKING_PATTERN.matcher(destination);
        if (dotMatcher.matches()) {
            return Optional.of(UUID.fromString(dotMatcher.group(1)));
        }
        return Optional.empty();
    }

    @Transactional
    public LocationUpdateResponse updateProviderLocation(UUID providerUserId, UpdateLocationRequest request) {
        if (request == null || request.latitude() == null || request.longitude() == null) {
            throw new IllegalArgumentException("Latitude and longitude are required.");
        }
        double lat = request.latitude();
        double lng = request.longitude();
        validateLocationPayload(lat, lng, request.accuracy());

        Instant now = Instant.now();
        Instant effectiveRecordedAt = request.recordedAt() != null ? request.recordedAt() : now;
        validateTimestampFreshness(effectiveRecordedAt, now);

        ProviderProfileEntity provider = providerProfileRepository.findByUserId(providerUserId)
            .orElseThrow(() -> new ResourceNotFoundException("PROVIDER_PROFILE_NOT_FOUND", "Provider profile not found."));

        if (provider.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new ForbiddenException("PROVIDER_NOT_VERIFIED", "Only verified providers can publish live locations.");
        }
        if (provider.getAvailabilityStatus() != AvailabilityStatus.ONLINE
            && provider.getAvailabilityStatus() != AvailabilityStatus.BUSY) {
            throw new ConflictException(
                "PROVIDER_OFFLINE",
                "Provider must be ONLINE or BUSY to publish live location updates."
            );
        }

        rateLimiterService.checkLimit("provider-location", provider.getId().toString(), 120, Duration.ofMinutes(1));

        Optional<ProviderHotGeoCache.HotLocation> currentHot = hotGeoCache.getHotLocation(provider.getId());
        if (currentHot.isPresent() && currentHot.get().updatedAt().isAfter(effectiveRecordedAt)) {
            throw new ConflictException(
                "STALE_LOCATION_UPDATE",
                "Location update is older than the latest recorded position."
            );
        }
        if (provider.getLocationUpdatedAt() != null && provider.getLocationUpdatedAt().isAfter(effectiveRecordedAt)) {
            throw new ConflictException(
                "STALE_LOCATION_UPDATE",
                "Location update is older than the latest checkpointed position."
            );
        }

        List<UUID> targetBookingIds = resolveTrackableBookingIds(provider.getId(), request.bookingId());

        String geohash7 = GeohashUtil.encode(lat, lng, 7);
        List<UUID> activeCategoryIds = providerServiceRepository.findAllByProviderIdAndActiveTrue(provider.getId())
            .stream()
            .map(ProviderServiceEntity::getCategoryId)
            .toList();

        boolean checkpointPersisted = shouldPersistCheckpoint(provider, lat, lng, effectiveRecordedAt);
        if (checkpointPersisted) {
            provider.setActiveLatitude(lat);
            provider.setActiveLongitude(lng);
            provider.setActiveGeohash(geohash7);
            provider.setLocationUpdatedAt(effectiveRecordedAt);
            providerProfileRepository.save(provider);

            ProviderLocationHistoryEntity history = new ProviderLocationHistoryEntity();
            history.setProviderId(provider.getId());
            history.setBookingId(
                request.bookingId() != null
                    ? request.bookingId()
                    : (targetBookingIds.isEmpty() ? null : targetBookingIds.get(0))
            );
            history.setLatitude(lat);
            history.setLongitude(lng);
            history.setGeohash(geohash7);
            history.setHeading(request.heading());
            history.setSpeedKmh(request.speedKmh());
            history.setRecordedAt(effectiveRecordedAt);
            locationHistoryRepository.save(history);
        }

        runAfterCommit(() -> {
            boolean applied = hotGeoCache.updateHotLocationIfNewer(
                provider.getId(),
                activeCategoryIds,
                lat,
                lng,
                geohash7,
                effectiveRecordedAt
            );
            if (!applied) {
                return;
            }
            for (UUID bookingId : targetBookingIds) {
                TrackingLocationEvent event = new TrackingLocationEvent(
                    bookingId,
                    provider.getId(),
                    lat,
                    lng,
                    request.accuracy(),
                    request.heading(),
                    request.speedKmh(),
                    effectiveRecordedAt
                );
                messagingTemplate.convertAndSend(trackingDestination(bookingId), event);
            }
        });

        return new LocationUpdateResponse(
            provider.getId(),
            lat,
            lng,
            geohash7,
            effectiveRecordedAt,
            checkpointPersisted,
            targetBookingIds
        );
    }

    @Transactional(readOnly = true)
    public void authorizeTrackingSubscription(AuthenticatedUser actor, String destination) {
        if (actor == null) {
            throw new AccessDeniedException("Authentication is required to subscribe to tracking.");
        }

        UUID bookingId = parseTrackingBookingId(destination)
            .orElseThrow(() -> new AccessDeniedException("Invalid or unsupported tracking destination."));

        BookingEntity booking = bookingRepository.findById(bookingId)
            .orElseThrow(() -> new AccessDeniedException("Booking not found for tracking subscription."));

        if (!booking.getStatus().isTrackable()) {
            throw new AccessDeniedException(
                "Live tracking is not active for booking in status " + booking.getStatus() + "."
            );
        }

        if (actor.role() == UserRole.ADMIN) {
            return;
        }
        if (actor.role() == UserRole.CUSTOMER && booking.getCustomerId().equals(actor.userId())) {
            return;
        }
        if (actor.role() == UserRole.PROVIDER) {
            boolean isAssignedProvider = providerProfileRepository.findById(booking.getProviderId())
                .map(p -> p.getUserId().equals(actor.userId()))
                .orElse(false);
            if (isAssignedProvider) {
                return;
            }
        }

        throw new AccessDeniedException("You are not authorized to track this booking.");
    }

    private List<UUID> resolveTrackableBookingIds(UUID providerId, UUID requestedBookingId) {
        if (requestedBookingId != null) {
            BookingEntity booking = bookingRepository.findById(requestedBookingId)
                .orElseThrow(() -> new ResourceNotFoundException("BOOKING_NOT_FOUND", "Booking not found."));
            if (!booking.getProviderId().equals(providerId)) {
                throw new ForbiddenException(
                    "BOOKING_PROVIDER_MISMATCH",
                    "Only the assigned provider can publish tracking updates for this booking."
                );
            }
            if (!booking.getStatus().isTrackable()) {
                throw new ConflictException(
                    "BOOKING_NOT_TRACKABLE",
                    "Live tracking is disabled for booking status " + booking.getStatus() + "."
                );
            }
            return List.of(booking.getId());
        }

        return bookingRepository.findByProviderIdAndStatusIn(providerId, TRACKABLE_STATUSES)
            .stream()
            .map(BookingEntity::getId)
            .toList();
    }

    private boolean shouldPersistCheckpoint(
        ProviderProfileEntity provider,
        double latitude,
        double longitude,
        Instant recordedAt
    ) {
        if (provider.getActiveLatitude() == null
            || provider.getActiveLongitude() == null
            || provider.getLocationUpdatedAt() == null) {
            return true;
        }

        long elapsedSeconds = Duration.between(provider.getLocationUpdatedAt(), recordedAt).getSeconds();
        if (elapsedSeconds >= properties.location().checkpointMinIntervalSeconds()) {
            return true;
        }

        double movedMeters = GeoDistanceUtil.haversineKm(
            provider.getActiveLatitude(),
            provider.getActiveLongitude(),
            latitude,
            longitude
        ) * 1000.0;
        return movedMeters >= properties.location().checkpointMinDistanceMeters();
    }

    private void validateLocationPayload(double latitude, double longitude, Double accuracy) {
        GeoDistanceUtil.validateCoordinates(latitude, longitude);
        if (Math.abs(latitude) < 1e-9 && Math.abs(longitude) < 1e-9) {
            throw new IllegalArgumentException("Unreasonable coordinates (0.0, 0.0) are not permitted.");
        }
        if (accuracy != null && (Double.isNaN(accuracy) || Double.isInfinite(accuracy) || accuracy < 0.0 || accuracy > 5000.0)) {
            throw new IllegalArgumentException("Location accuracy must be between 0 and 5000 meters.");
        }
    }

    private void validateTimestampFreshness(Instant recordedAt, Instant now) {
        if (recordedAt.isAfter(now.plusSeconds(120))) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "INVALID_LOCATION_TIMESTAMP",
                "Location timestamp cannot be more than 120 seconds in the future."
            );
        }
        Instant staleCutoff = now.minusSeconds(properties.discovery().staleLocationSeconds());
        if (recordedAt.isBefore(staleCutoff)) {
            throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "STALE_LOCATION_UPDATE",
                "Location timestamp is stale and exceeds the allowed freshness window."
            );
        }
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
