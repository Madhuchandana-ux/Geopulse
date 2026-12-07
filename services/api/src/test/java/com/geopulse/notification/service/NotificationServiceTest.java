package com.geopulse.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.notification.entity.NotificationEntity;
import com.geopulse.notification.repository.NotificationRepository;
import com.geopulse.notification.repository.ProcessedEventRepository;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.repository.ProviderProfileRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private ProcessedEventRepository processedEventRepository;
    @Mock
    private ProviderProfileRepository providerProfileRepository;
    @Mock
    private ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(
            notificationRepository,
            processedEventRepository,
            providerProfileRepository,
            new ObjectMapper(),
            messagingTemplateProvider
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void processOutboxDomainEventShouldCreateNotificationOnceAndSkipDuplicates() {
        UUID eventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();

        ProviderProfileEntity provider = new ProviderProfileEntity();
        provider.setId(providerId);
        provider.setUserId(providerUserId);

        String payload = """
            {"bookingId":"%s","referenceCode":"GP-20261207-ABC123","status":"REQUESTED","customerId":"%s","providerId":"%s"}
            """.formatted(bookingId, customerId, providerId);

        when(processedEventRepository.claimEvent(eventId, "geopulse-api-cg"))
            .thenReturn(1)
            .thenReturn(0);
        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));
        when(notificationRepository.saveAll(anyList())).thenAnswer(inv -> {
            List<NotificationEntity> list = inv.getArgument(0);
            list.forEach(n -> n.setId(UUID.randomUUID()));
            return list;
        });

        boolean firstProcessed = notificationService.processOutboxDomainEvent(
            eventId,
            "geopulse-api-cg",
            "BOOKING_CREATED",
            payload
        );
        boolean duplicateProcessed = notificationService.processOutboxDomainEvent(
            eventId,
            "geopulse-api-cg",
            "BOOKING_CREATED",
            payload
        );

        assertThat(firstProcessed).isTrue();
        assertThat(duplicateProcessed).isFalse();

        ArgumentCaptor<List<NotificationEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getUserId()).isEqualTo(providerUserId);
        assertThat(captor.getValue().get(0).getType()).isEqualTo("BOOKING_CREATED");
    }

    @Test
    void markAsReadShouldRejectOtherUsers() {
        UUID ownerId = UUID.randomUUID();
        UUID attackerId = UUID.randomUUID();
        UUID notificationId = UUID.randomUUID();

        NotificationEntity entity = new NotificationEntity();
        entity.setId(notificationId);
        entity.setUserId(ownerId);
        entity.setType("BOOKING_ACCEPTED");
        entity.setTitle("Booking Accepted");
        entity.setBody("Accepted");

        when(notificationRepository.findById(notificationId)).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> notificationService.markAsRead(attackerId, notificationId))
            .isInstanceOf(ForbiddenException.class);
        verify(notificationRepository, never()).save(any());

        when(notificationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var dto = notificationService.markAsRead(ownerId, notificationId);
        assertThat(dto.read()).isTrue();
        assertThat(dto.readAt()).isNotNull();
        verify(notificationRepository).save(eq(entity));
    }

    @Test
    @SuppressWarnings("unchecked")
    void processOutboxDomainEventShouldNotifyProviderOnVerificationAndBothOnCancel() {
        UUID verifyEventId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        when(processedEventRepository.claimEvent(any(), eq("geopulse-api-cg"))).thenReturn(1);
        when(notificationRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        notificationService.processOutboxDomainEvent(
            verifyEventId,
            "geopulse-api-cg",
            "PROVIDER_VERIFICATION_UPDATED",
            """
            {"providerId":"%s","providerUserId":"%s","status":"VERIFIED","reason":"Docs approved"}
            """.formatted(providerId, providerUserId)
        );

        ProviderProfileEntity provider = new ProviderProfileEntity();
        provider.setId(providerId);
        provider.setUserId(providerUserId);
        when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));

        notificationService.processOutboxDomainEvent(
            UUID.randomUUID(),
            "geopulse-api-cg",
            "BOOKING_CANCELLED",
            """
            {"bookingId":"%s","referenceCode":"GP-1","status":"CANCELLED","customerId":"%s","providerId":"%s"}
            """.formatted(bookingId, customerId, providerId)
        );

        ArgumentCaptor<List<NotificationEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(notificationRepository, org.mockito.Mockito.times(2)).saveAll(captor.capture());
        List<List<NotificationEntity>> batches = captor.getAllValues();
        assertThat(batches.get(0)).hasSize(1);
        assertThat(batches.get(0).get(0).getUserId()).isEqualTo(providerUserId);
        assertThat(batches.get(0).get(0).getTitle()).contains("VERIFIED");

        assertThat(batches.get(1)).hasSize(2);
        assertThat(batches.get(1)).extracting(NotificationEntity::getUserId)
            .containsExactlyInAnyOrder(customerId, providerUserId);
    }
}
