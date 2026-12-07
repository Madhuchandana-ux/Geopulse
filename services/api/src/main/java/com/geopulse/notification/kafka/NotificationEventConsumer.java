package com.geopulse.notification.kafka;

import com.geopulse.common.outbox.OutboxRelayScheduler;
import com.geopulse.notification.service.NotificationService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class NotificationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventConsumer.class);

    private final NotificationService notificationService;
    private final String consumerGroup;

    public NotificationEventConsumer(
        NotificationService notificationService,
        @Value("${spring.kafka.consumer.group-id:geopulse-api-cg}") String consumerGroup
    ) {
        this.notificationService = notificationService;
        this.consumerGroup = consumerGroup;
    }

    @KafkaListener(
        topics = {
            "${geopulse.kafka.topics.booking-events:geopulse.booking.events}",
            "${geopulse.kafka.topics.admin-events:geopulse.admin.events}"
        },
        groupId = "${spring.kafka.consumer.group-id:geopulse-api-cg}"
    )
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        UUID eventId = resolveEventId(record);
        String eventType = readHeader(record, OutboxRelayScheduler.HEADER_EVENT_TYPE);
        if (eventType == null || eventType.isBlank()) {
            log.debug("Skipping Kafka record without X-Event-Type header topic={} offset={}", record.topic(), record.offset());
            return;
        }
        notificationService.processOutboxDomainEvent(eventId, consumerGroup, eventType, record.value());
    }

    private static UUID resolveEventId(ConsumerRecord<String, String> record) {
        String raw = readHeader(record, OutboxRelayScheduler.HEADER_EVENT_ID);
        if (raw != null && !raw.isBlank()) {
            try {
                return UUID.fromString(raw.trim());
            } catch (IllegalArgumentException ignored) {
                // Fall back to deterministic record identity
            }
        }
        String synthetic = record.topic() + ":" + record.partition() + ":" + record.offset();
        return UUID.nameUUIDFromBytes(synthetic.getBytes(StandardCharsets.UTF_8));
    }

    private static String readHeader(ConsumerRecord<String, String> record, String headerName) {
        Header header = record.headers().lastHeader(headerName);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
