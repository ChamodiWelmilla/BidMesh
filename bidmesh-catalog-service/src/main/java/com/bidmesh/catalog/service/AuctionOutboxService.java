package com.bidmesh.catalog.service;

import com.bidmesh.catalog.messaging.AuctionChangedEvent;
import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionOutboxEvent;
import com.bidmesh.catalog.repository.AuctionOutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
public class AuctionOutboxService {
    private static final String TOPIC = "auction-lifecycle";

    private final AuctionOutboxRepository auctionOutboxRepository;
    private final ObjectMapper objectMapper;

    public void enqueue(Auction auction, boolean deleted) {
        AuctionChangedEvent event = AuctionChangedEvent.builder()
                .auctionId(auction.getId())
                .catalogVersion(auction.getVersion() == null ? 0 : auction.getVersion())
                .itemId(auction.getItem().getId())
                .itemName(auction.getItem().getName())
                .itemDescription(auction.getItem().getDescription())
                .itemImageUrl(auction.getItem().getImageUrl())
                .creatorId(auction.getCreatorId())
                .creatorUsername(auction.getCreatorUsername())
                .startPrice(auction.getStartPrice())
                .currentPrice(auction.getCurrentPrice())
                .startTime(auction.getStartTime())
                .endTime(auction.getEndTime())
                .status(auction.getStatus().name())
                .bidCount(auction.getBidCount())
                .deleted(deleted)
                .build();
        try {
            auctionOutboxRepository.save(AuctionOutboxEvent.builder()
                    .auctionId(auction.getId())
                    .topic(TOPIC)
                    .messageKey(auction.getId().toString())
                    .payload(objectMapper.writeValueAsString(event))
                    .createdAt(LocalDateTime.now())
                    .build());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize auction lifecycle event", e);
        }
    }
}
