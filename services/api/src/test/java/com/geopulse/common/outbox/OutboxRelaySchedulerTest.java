package com.geopulse.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.config.GeoPulseProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

@ExtendWith(MockitoExtension.class)
class OutboxRelaySchedulerTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;
    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private OutboxRelayScheduler scheduler;

    @BeforeEach
    void setUp() {
        GeoPulseProperties properties = new GeoPulseProperties(
            new GeoPulseProperties.Cors(List.of("http://localhost:5173")),
            new GeoPulseProperties.Security(
                new GeoPulseProperties.Security.Jwt("0123456789abcdef0123456789abcdef0123456789abcdef", 900, 604800),
                new GeoPulseProperties.Security.Cookie(false, "Lax")
            ),
            new GeoPulseProperties.Discovery(300, 5.0, 25.0),
            new GeoPulseProperties.Location(15, 50.0, 300),
            new GeoPulseProperties.Outbox(1000, 50, 2),
            new GeoPulseProperties.Kafka(new GeoPulseProperties.Kafka.Topics("b", "p", "l", "a"))
        );
        scheduler = new OutboxRelayScheduler(outboxEventRepository, kafkaTemplate, properties);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishPendingShouldMarkSuccessfulEventsPublishedAndAttachEventHeaders() {
        OutboxEventEntity event = pendingEvent();
        when(outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(any(), any(), any()))
            .thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.completedFuture(null));

        scheduler.publishPending();

        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(recordCaptor.capture());
        ProducerRecord<String, String> sent = recordCaptor.getValue();
        assertThat(sent.topic()).isEqualTo("geopulse.booking.events");
        assertThat(sent.key()).isEqualTo(event.getPartitionKey());
        assertThat(sent.value()).isEqualTo("{}");
        assertThat(new String(sent.headers().lastHeader(OutboxRelayScheduler.HEADER_EVENT_ID).value(), StandardCharsets.UTF_8))
            .isEqualTo(event.getId().toString());
        assertThat(new String(sent.headers().lastHeader(OutboxRelayScheduler.HEADER_EVENT_TYPE).value(), StandardCharsets.UTF_8))
            .isEqualTo("BOOKING_CREATED");

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(event.getPublishedAt()).isNotNull();
        verify(outboxEventRepository).save(event);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishPendingShouldRetryThenFailAfterMaxAttempts() {
        OutboxEventEntity event = pendingEvent();
        event.setRetryCount(1);
        when(outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(any(), any(), any()))
            .thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));

        scheduler.publishPending();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(event.getRetryCount()).isEqualTo(2);
        assertThat(event.getLastError()).contains("broker unavailable");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishPendingShouldScheduleExponentialRetryBeforeMaxAttempts() {
        OutboxEventEntity event = pendingEvent();
        event.setRetryCount(0);
        Instant before = Instant.now();

        when(outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(any(), any(), any()))
            .thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker timeout")));

        scheduler.publishPending();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.RETRY);
        assertThat(event.getRetryCount()).isEqualTo(1);
        assertThat(event.getLastError()).contains("broker timeout");
        assertThat(event.getNextRetryAt()).isAfterOrEqualTo(before.plusMillis(900));
        verify(outboxEventRepository).save(event);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishPendingShouldClearPreviousErrorWhenRetrySucceeds() {
        OutboxEventEntity event = pendingEvent();
        event.setStatus(OutboxEventStatus.RETRY);
        event.setRetryCount(1);
        event.setLastError("transient disconnect");

        when(outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(any(), any(), any()))
            .thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.completedFuture(null));

        scheduler.publishPending();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(event.getLastError()).isNull();
        assertThat(event.getPublishedAt()).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishPendingShouldPopulateClassNameWhenFailureHasNoMessage() {
        OutboxEventEntity event = pendingEvent();
        event.setRetryCount(0);

        when(outboxEventRepository.findByStatusInAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(any(), any(), any()))
            .thenReturn(List.of(event));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
            .thenReturn(CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException()));

        scheduler.publishPending();

        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.RETRY);
        assertThat(event.getLastError()).isEqualTo("TimeoutException");
    }

    private static OutboxEventEntity pendingEvent() {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setId(UUID.randomUUID());
        event.setAggregateType("BOOKING");
        event.setAggregateId(UUID.randomUUID());
        event.setEventType("BOOKING_CREATED");
        event.setTopic("geopulse.booking.events");
        event.setPartitionKey(UUID.randomUUID().toString());
        event.setPayload("{}");
        event.setStatus(OutboxEventStatus.PENDING);
        event.setRetryCount(0);
        event.setNextRetryAt(Instant.now().minusSeconds(1));
        return event;
    }
}
