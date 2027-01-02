package com.bidmesh.catalog.repository;

import com.bidmesh.catalog.model.ProcessedEvent;
import com.bidmesh.catalog.model.ProcessedEventId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, ProcessedEventId> {
    @Modifying
    @Query(value = """
            INSERT INTO processed_events (consumer_name, event_id, processed_at)
            VALUES (:consumerName, :eventId, CURRENT_TIMESTAMP)
            ON CONFLICT (consumer_name, event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("consumerName") String consumerName,
            @Param("eventId") String eventId);
}
