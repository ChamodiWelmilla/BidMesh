package com.bidmesh.bidding.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "processed_events", indexes = {
        @Index(name = "idx_processed_events_auction", columnList = "auction_id, consumer_name")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProcessedEvent {
    @EmbeddedId
    private ProcessedEventId id;

    @Column(name = "auction_id")
    private Long auctionId;

    @Column(name = "processed_at", nullable = false)
    private LocalDateTime processedAt;
}
