package com.bidmesh.catalog.repository;

import com.bidmesh.catalog.model.AuctionOutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface AuctionOutboxRepository extends JpaRepository<AuctionOutboxEvent, Long> {
    @Query(value = """
            SELECT event.*
            FROM catalog_outbox_events event
            WHERE event.published_at IS NULL
              AND NOT EXISTS (
                  SELECT 1
                  FROM catalog_outbox_events earlier
                  WHERE earlier.auction_id = event.auction_id
                    AND earlier.id < event.id
                    AND earlier.published_at IS NULL
              )
            ORDER BY event.id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<AuctionOutboxEvent> findNextPendingEventForUpdate();
}
