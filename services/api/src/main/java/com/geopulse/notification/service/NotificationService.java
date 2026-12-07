package com.geopulse.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.notification.dto.NotificationDto;
import com.geopulse.notification.entity.NotificationEntity;
import com.geopulse.notification.repository.NotificationRepository;
import com.geopulse.notification.repository.ProcessedEventRepository;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.repository.ProviderProfileRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notificationRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider;

    public NotificationService(
        NotificationRepository notificationRepository,
        ProcessedEventRepository processedEventRepository,
        ProviderProfileRepository providerProfileRepository,
        ObjectMapper objectMapper,
        ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider
    ) {
        this.notificationRepository = notificationRepository;
        this.processedEventRepository = processedEventRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.objectMapper = objectMapper;
        this.messagingTemplateProvider = messagingTemplateProvider;
    }

    @Transactional(readOnly = true)
    public PageResponse<NotificationDto> listNotifications(UUID userId, boolean unreadOnly, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        var pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));

        Page<NotificationEntity> result = unreadOnly
            ? notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId, pageable)
            : notificationRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);

        return PageResponse.from(result.map(this::toDto));
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return notificationRepository.countByUserIdAndReadFalse(userId);
    }

    @Transactional
    public NotificationDto markAsRead(UUID userId, UUID notificationId) {
        NotificationEntity entity = notificationRepository.findById(notificationId)
            .orElseThrow(() -> new ResourceNotFoundException("NOTIFICATION_NOT_FOUND", "Notification not found."));
        if (!entity.getUserId().equals(userId)) {
            throw new ForbiddenException("NOTIFICATION_ACCESS_DENIED", "You cannot modify another user's notification.");
        }
        if (!entity.isRead()) {
            entity.setRead(true);
            entity.setReadAt(Instant.now());
            entity = notificationRepository.save(entity);
        }
        return toDto(entity);
    }

    @Transactional
    public int markAllAsRead(UUID userId) {
        return notificationRepository.markAllRead(userId, Instant.now());
    }

    @Transactional
    public boolean processOutboxDomainEvent(
        UUID eventId,
        String consumerGroup,
        String eventType,
        String payloadJson
    ) {
        int claimed = processedEventRepository.claimEvent(eventId, consumerGroup);
        if (claimed == 0) {
            log.debug("Skipping already processed eventId={} consumerGroup={}", eventId, consumerGroup);
            return false;
        }

        if (eventType == null || payloadJson == null || payloadJson.isBlank()) {
            return true;
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(payloadJson);
        } catch (Exception ex) {
            log.warn("Failed to parse event payload eventId={} eventType={}", eventId, eventType, ex);
            return true;
        }

        List<NotificationEntity> toSave = buildNotifications(eventType, payload, payloadJson);
        if (toSave.isEmpty()) {
            return true;
        }

        List<NotificationEntity> saved = notificationRepository.saveAll(toSave);
        pushRealtimeUpdates(saved, eventType, payload);
        return true;
    }

    private List<NotificationEntity> buildNotifications(String eventType, JsonNode payload, String rawPayload) {
        List<NotificationEntity> notifications = new ArrayList<>();
        if (eventType.startsWith("BOOKING_")) {
            UUID bookingId = parseUuid(payload.path("bookingId").asText(null));
            UUID customerId = parseUuid(payload.path("customerId").asText(null));
            UUID providerId = parseUuid(payload.path("providerId").asText(null));
            String ref = payload.path("referenceCode").asText("");
            String refLabel = ref.isBlank() ? "your booking" : "booking " + ref;

            UUID providerUserId = providerId == null
                ? null
                : providerProfileRepository.findById(providerId).map(ProviderProfileEntity::getUserId).orElse(null);

            switch (eventType) {
                case "BOOKING_CREATED" -> {
                    if (providerUserId != null) {
                        notifications.add(createEntity(
                            providerUserId,
                            bookingId,
                            eventType,
                            "New Booking Request",
                            "You received a new request for " + refLabel + ".",
                            rawPayload
                        ));
                    }
                }
                case "BOOKING_ACCEPTED" -> addIfUserPresent(
                    notifications,
                    customerId,
                    bookingId,
                    eventType,
                    "Booking Accepted",
                    "Your provider accepted " + refLabel + ".",
                    rawPayload
                );
                case "BOOKING_REJECTED" -> addIfUserPresent(
                    notifications,
                    customerId,
                    bookingId,
                    eventType,
                    "Booking Declined",
                    "The provider declined " + refLabel + ".",
                    rawPayload
                );
                case "BOOKING_PROVIDER_EN_ROUTE" -> addIfUserPresent(
                    notifications,
                    customerId,
                    bookingId,
                    eventType,
                    "Provider En Route",
                    "Your provider is on the way for " + refLabel + ".",
                    rawPayload
                );
                case "BOOKING_IN_PROGRESS" -> addIfUserPresent(
                    notifications,
                    customerId,
                    bookingId,
                    eventType,
                    "Service Started",
                    "Work has started for " + refLabel + ".",
                    rawPayload
                );
                case "BOOKING_COMPLETED" -> addIfUserPresent(
                    notifications,
                    customerId,
                    bookingId,
                    eventType,
                    "Service Completed",
                    "Your provider marked " + refLabel + " as completed.",
                    rawPayload
                );
                case "BOOKING_CANCELLED" -> {
                    addIfUserPresent(
                        notifications,
                        customerId,
                        bookingId,
                        eventType,
                        "Booking Cancelled",
                        "Status updated to CANCELLED for " + refLabel + ".",
                        rawPayload
                    );
                    if (providerUserId != null && !providerUserId.equals(customerId)) {
                        notifications.add(createEntity(
                            providerUserId,
                            bookingId,
                            eventType,
                            "Booking Cancelled",
                            "Status updated to CANCELLED for " + refLabel + ".",
                            rawPayload
                        ));
                    }
                }
                default -> {
                    // Other booking event types ignored cleanly
                }
            }
        } else if ("PROVIDER_VERIFICATION_UPDATED".equals(eventType)) {
            UUID providerUserId = parseUuid(payload.path("providerUserId").asText(null));
            String status = payload.path("status").asText("UPDATED");
            String reason = payload.path("reason").asText("");
            String body = reason.isBlank()
                ? "Your provider verification status is now " + status + "."
                : "Your provider verification status is now " + status + ": " + reason;
            addIfUserPresent(
                notifications,
                providerUserId,
                null,
                eventType,
                "Verification Status: " + status,
                body,
                rawPayload
            );
        }
        return notifications;
    }

    private void pushRealtimeUpdates(List<NotificationEntity> saved, String eventType, JsonNode payload) {
        SimpMessagingTemplate template = messagingTemplateProvider.getIfAvailable();
        if (template == null) {
            return;
        }
        String bookingIdText = payload.path("bookingId").asText(null);
        String statusText = payload.path("status").asText(null);

        for (NotificationEntity entity : saved) {
            try {
                NotificationDto dto = toDto(entity);
                template.convertAndSendToUser(entity.getUserId().toString(), "/queue/notifications", dto);
                if (eventType.startsWith("BOOKING_") && bookingIdText != null) {
                    template.convertAndSendToUser(
                        entity.getUserId().toString(),
                        "/queue/bookings",
                        Map.of(
                            "bookingId", bookingIdText,
                            "status", statusText == null ? "" : statusText,
                            "eventType", eventType
                        )
                    );
                }
            } catch (Exception ex) {
                log.debug("Failed to push STOMP notification to userId={}: {}", entity.getUserId(), ex.getMessage());
            }
        }
    }

    private static void addIfUserPresent(
        List<NotificationEntity> target,
        UUID userId,
        UUID bookingId,
        String type,
        String title,
        String body,
        String metadata
    ) {
        if (userId != null) {
            target.add(createEntity(userId, bookingId, type, title, body, metadata));
        }
    }

    private static NotificationEntity createEntity(
        UUID userId,
        UUID bookingId,
        String type,
        String title,
        String body,
        String metadata
    ) {
        NotificationEntity entity = new NotificationEntity();
        entity.setUserId(userId);
        entity.setBookingId(bookingId);
        entity.setType(type);
        entity.setTitle(title);
        entity.setBody(body);
        entity.setMetadata(metadata);
        entity.setRead(false);
        return entity;
    }

    private NotificationDto toDto(NotificationEntity entity) {
        return new NotificationDto(
            entity.getId(),
            entity.getBookingId(),
            entity.getType(),
            entity.getTitle(),
            entity.getBody(),
            entity.isRead(),
            entity.getReadAt(),
            entity.getCreatedAt()
        );
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
