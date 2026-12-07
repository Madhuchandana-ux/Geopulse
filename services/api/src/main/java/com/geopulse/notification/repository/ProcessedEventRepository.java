package com.geopulse.notification.repository;

import com.geopulse.notification.entity.ProcessedEventEntity;
import com.geopulse.notification.entity.ProcessedEventId;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEventEntity, ProcessedEventId> {

    @Modifying
    @Query(
        value = """
            INSERT INTO processed_events (event_id, consumer_group, processed_at)
            VALUES (:eventId, :consumerGroup, NOW())
            ON CONFLICT (event_id, consumer_group) DO NOTHING
            """,
        nativeQuery = true
    )
    int claimEvent(@Param("eventId") UUID eventId, @Param("consumerGroup") String consumerGroup);
}
