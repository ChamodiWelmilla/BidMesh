package com.bidmesh.catalog.consumer;

import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.config.KafkaConfig;
import com.bidmesh.catalog.messaging.BidPlacedEvent;
import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.repository.ProcessedEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class CatalogBidConsumer {

    private final AuctionRepository auctionRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = {KafkaConfig.AUCTION_BIDS_TOPIC, KafkaConfig.CATALOG_BID_REPLAY_TOPIC},
            groupId = "bidmesh-catalog-group",
            containerFactory = "catalogBidKafkaListenerContainerFactory")
    @Transactional
    public void handleBidPlacedEvent(String payload) throws JsonProcessingException {
        BidPlacedEvent event = objectMapper.readValue(payload, BidPlacedEvent.class);
        if (event.getBidId() == null
                || event.getAuctionId() == null
                || event.getAmount() == null
                || event.getAmount().signum() <= 0
                || event.getBidCount() <= 0) {
            throw new IllegalArgumentException("Bid event is missing required fields or has invalid values");
        }
        String eventId = event.getEventId() == null || event.getEventId().isBlank()
                ? "bid:" + event.getBidId()
                : event.getEventId();
        if (processedEventRepository.insertIfAbsent("bidmesh-catalog-group", eventId) == 0) {
            log.debug("Skipping duplicate Catalog bid event {}", eventId);
            return;
        }
        log.info("Catalog Service updating auction {} with new price {}", event.getAuctionId(), event.getAmount());
        Optional<Auction> optionalAuction = auctionRepository.findById(event.getAuctionId());
        if (optionalAuction.isPresent()) {
            Auction auction = optionalAuction.get();
            if (auction.isDeleted() || event.getBidCount() <= auction.getBidCount()) {
                return;
            }
            auction.setCurrentPrice(event.getAmount());
            auction.setBidCount(event.getBidCount());
            auctionRepository.save(auction);
        }
    }
}
