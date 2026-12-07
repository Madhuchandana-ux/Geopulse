package com.geopulse.notification.kafka;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.geopulse.common.outbox.OutboxRelayScheduler;
import com.geopulse.notification.service.NotificationService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NotificationEventConsumerTest {

    @Mock
    private NotificationService notificationService;

    private NotificationEventConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new NotificationEventConsumer(notificationService, "geopulse-api-cg");
    }

    @Test
    void onDomainEventShouldForwardEventIdAndTypeHeaders() {
        UUID eventId = UUID.randomUUID();
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
            "geopulse.booking.events",
            0,
            12L,
            "bk-1",
            "{\"bookingId\":\"11111111-1111-1111-1111-111111111111\"}"
        );
        record.headers().add(OutboxRelayScheduler.HEADER_EVENT_ID, eventId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(OutboxRelayScheduler.HEADER_EVENT_TYPE, "BOOKING_ACCEPTED".getBytes(StandardCharsets.UTF_8));

        consumer.onDomainEvent(record);

        verify(notificationService).processOutboxDomainEvent(
            eq(eventId),
            eq("geopulse-api-cg"),
            eq("BOOKING_ACCEPTED"),
            eq(record.value())
        );
    }

    @Test
    void onDomainEventShouldSkipRecordsWithoutEventTypeHeader() {
        ConsumerRecord<String, String> record = new ConsumerRecord<>("geopulse.booking.events", 0, 1L, "k", "{}");

        consumer.onDomainEvent(record);

        verify(notificationService, never()).processOutboxDomainEvent(any(), any(), any(), any());
    }

    @Test
    void onDomainEventShouldDeriveDeterministicEventIdWhenHeaderMissing() {
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
            "geopulse.booking.events",
            2,
            44L,
            "bk-2",
            "{\"bookingId\":\"22222222-2222-2222-2222-222222222222\"}"
        );
        record.headers().add(OutboxRelayScheduler.HEADER_EVENT_TYPE, "BOOKING_COMPLETED".getBytes(StandardCharsets.UTF_8));
        record.headers().add(OutboxRelayScheduler.HEADER_EVENT_ID, "not-a-uuid".getBytes(StandardCharsets.UTF_8));

        UUID expected = UUID.nameUUIDFromBytes("geopulse.booking.events:2:44".getBytes(StandardCharsets.UTF_8));

        consumer.onDomainEvent(record);

        verify(notificationService).processOutboxDomainEvent(
            eq(expected),
            eq("geopulse-api-cg"),
            eq("BOOKING_COMPLETED"),
            eq(record.value())
        );
    }
}
