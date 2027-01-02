package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.config.KafkaConfig;
import com.bidmesh.bidding.dto.BidNotification;
import com.bidmesh.bidding.messaging.BidPlacedEvent;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.ProcessedEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class BidConsumer {
    private static final String CONSUMER_NAME = "bidmesh-bidding-websocket";

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final ProcessedEventRepository processedEventRepository;
    private final AuctionRepository auctionRepository;

    @KafkaListener(
            topics = {KafkaConfig.AUCTION_BIDS_TOPIC, KafkaConfig.WEBSOCKET_BID_REPLAY_TOPIC},
            groupId = "bidmesh-bidding-websocket",
            containerFactory = "bidNotificationKafkaListenerContainerFactory")
    @Transactional
    public void broadcastBid(String payload) throws JsonProcessingException {
        BidPlacedEvent event = objectMapper.readValue(payload, BidPlacedEvent.class);
        if (event.getBidId() == null
                || event.getAuctionId() == null
                || event.getAmount() == null
                || event.getAmount().signum() <= 0
                || event.getBidderUsername() == null
                || event.getBidTime() == null
                || event.getBidCount() <= 0) {
            throw new IllegalArgumentException("Bid event is missing required fields or has invalid values");
        }

        String eventId = event.getEventId() == null || event.getEventId().isBlank()
                ? "bid:" + event.getBidId()
                : event.getEventId();
        if (auctionRepository.findById(event.getAuctionId())
                .map(auction -> auction.getStatus() == AuctionStatus.COMPLETED)
                .orElse(false)) {
            processedEventRepository.deleteForAuction(CONSUMER_NAME, event.getAuctionId());
            log.debug("Skipping WebSocket bid event {} for completed auction {}", eventId, event.getAuctionId());
            return;
        }
        if (processedEventRepository.insertIfAbsent(CONSUMER_NAME, eventId, event.getAuctionId()) == 0) {
            log.debug("Skipping duplicate WebSocket bid event {}", eventId);
            return;
        }

        BidNotification notification = BidNotification.builder()
                .bidId(event.getBidId())
                .auctionId(event.getAuctionId())
                .currentPrice(event.getAmount())
                .lastBidder(event.getBidderUsername())
                .bidTime(event.getBidTime())
                .bidCount(event.getBidCount())
                .build();

        messagingTemplate.convertAndSend("/topic/auction/" + event.getAuctionId(), notification);

        log.info("Broadcast bid for auction {} at {}", event.getAuctionId(), event.getAmount());
    }
}
