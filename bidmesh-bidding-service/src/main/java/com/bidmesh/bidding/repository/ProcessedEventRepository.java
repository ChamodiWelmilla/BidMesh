package com.bidmesh.bidding.repository;

import com.bidmesh.bidding.model.ProcessedEvent;
import com.bidmesh.bidding.model.ProcessedEventId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, ProcessedEventId> {
    @Modifying
    @Query(value = """
            INSERT INTO processed_events (consumer_name, event_id, auction_id, processed_at)
            VALUES (:consumerName, :eventId, :auctionId, CURRENT_TIMESTAMP)
            ON CONFLICT (consumer_name, event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("consumerName") String consumerName,
            @Param("eventId") String eventId,
            @Param("auctionId") Long auctionId);

    @Modifying
    @Query(value = """
            DELETE FROM processed_events
            WHERE consumer_name = :consumerName
              AND (
                    auction_id = :auctionId
                    OR event_id IN (
                        SELECT 'bid:' || id::text
                        FROM bidding_bids
                        WHERE auction_id = :auctionId
                    )
              )
            """, nativeQuery = true)
    int deleteForAuction(
            @Param("consumerName") String consumerName,
            @Param("auctionId") Long auctionId);
}
