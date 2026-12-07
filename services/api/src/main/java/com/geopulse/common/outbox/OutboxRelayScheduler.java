package com.geopulse.common.outbox;

import com.geopulse.common.config.GeoPulseProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutboxRelayScheduler {

    public static final String HEADER_EVENT_ID = "X-Event-Id";
    public static final String HEADER_EVENT_TYPE = "X-Event-Type";
    public static final String HEADER_AGGREGATE_TYPE = "X-Aggregate-Type";
    public static final String HEADER_AGGREGATE_ID = "X-Aggregate-Id";

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final GeoPulseProperties properties;

    public OutboxRelayScheduler(
        OutboxEventRepository outboxEventRepository,
        KafkaTemplate<String, String> kafkaTemplate,
        GeoPulseProperties properties
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${geopulse.outbox.poll-interval-ms:1000}")
    @Transactional
    public void publishPending() {
        int batchSize = Math.max(properties.outbox().batchSize(), 1);
        List<OutboxEventEntity> batch = outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
            EnumSet.of(OutboxEventStatus.PENDING, OutboxEventStatus.RETRY),
            Instant.now(),
            PageRequest.of(0, batchSize)
        );
        for (OutboxEventEntity event : batch) {
            try {
                ProducerRecord<String, String> record = new ProducerRecord<>(
                    event.getTopic(),
                    event.getPartitionKey(),
                    event.getPayload()
                );
                addHeader(record, HEADER_EVENT_ID, event.getId().toString());
                addHeader(record, HEADER_EVENT_TYPE, event.getEventType());
                addHeader(record, HEADER_AGGREGATE_TYPE, event.getAggregateType());
                addHeader(record, HEADER_AGGREGATE_ID, event.getAggregateId().toString());

                kafkaTemplate.send(record).get(6, TimeUnit.SECONDS);
                event.setStatus(OutboxEventStatus.PUBLISHED);
                event.setPublishedAt(Instant.now());
                event.setLastError(null);
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                int retries = event.getRetryCount() + 1;
                event.setRetryCount(retries);
                String errorSummary = formatError(ex);
                event.setLastError(truncate(errorSummary, 1000));
                if (retries >= properties.outbox().maxRetries()) {
                    event.setStatus(OutboxEventStatus.FAILED);
                    log.error("Outbox event {} failed after {} retries: {}", event.getId(), retries, errorSummary);
                } else {
                    event.setStatus(OutboxEventStatus.RETRY);
                    long backoffMs = Math.min(Duration.ofSeconds(30).toMillis(), (long) Math.pow(2, retries) * 500L);
                    event.setNextRetryAt(Instant.now().plusMillis(backoffMs));
                    log.warn("Outbox event {} publish failed (attempt {}); retrying: {}", event.getId(), retries, errorSummary);
                }
            }
            outboxEventRepository.save(event);
        }
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        if (value != null) {
            record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String formatError(Throwable ex) {
        Throwable root = ex.getCause() != null ? ex.getCause() : ex;
        String message = root.getMessage();
        if (message == null || message.isBlank()) {
            return root.getClass().getSimpleName();
        }
        return root.getClass().getSimpleName() + ": " + message;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
