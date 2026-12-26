package com.bidmesh.bidding.repository;

import com.bidmesh.bidding.model.BidOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface BidOutboxRepository extends JpaRepository<BidOutboxEvent, Long> {
    @Query(value = """
            SELECT event.*
            FROM bidding_outbox_events event
            WHERE event.published_at IS NULL
              AND NOT EXISTS (
                  SELECT 1
                  FROM bidding_outbox_events earlier
                  WHERE earlier.auction_id = event.auction_id
                    AND earlier.id < event.id
                    AND earlier.published_at IS NULL
              )
            ORDER BY event.id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<BidOutboxEvent> findNextPendingEventForUpdate();
}
