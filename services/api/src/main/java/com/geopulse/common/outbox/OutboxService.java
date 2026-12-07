package com.geopulse.common.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geopulse.common.config.GeoPulseProperties;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final GeoPulseProperties properties;

    public OutboxService(
        OutboxEventRepository outboxEventRepository,
        ObjectMapper objectMapper,
        GeoPulseProperties properties
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Transactional
    public void enqueue(
        String aggregateType,
        UUID aggregateId,
        String eventType,
        String topic,
        String partitionKey,
        Object payload
    ) {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setAggregateType(aggregateType);
        event.setAggregateId(aggregateId);
        event.setEventType(eventType);
        event.setTopic(topic);
        event.setPartitionKey(partitionKey);
        event.setPayload(writeJson(payload));
        event.setHeaders(writeJson(Map.of("eventType", eventType, "aggregateType", aggregateType)));
        event.setStatus(OutboxEventStatus.PENDING);
        event.setRetryCount(0);
        event.setNextRetryAt(Instant.now());
        outboxEventRepository.save(event);
    }

    public String bookingTopic() {
        return properties.kafka().topics().bookingEvents();
    }

    public String adminTopic() {
        return properties.kafka().topics().adminEvents();
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox payload.", ex);
        }
    }
}
