package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.dto.BidNotification;
import com.bidmesh.bidding.messaging.BidPlacedEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
@RequiredArgsConstructor
@Slf4j
public class BidConsumer {
    private static final String PROCESSED_BID_KEY_PREFIX = "bid-notification:sent:";
    private static final Duration DEDUPLICATION_TTL = Duration.ofDays(31);

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;
    private final StringRedisTemplate redisTemplate;

    @KafkaListener(
            topics = "auction-bids",
            groupId = "bidmesh-bidding-websocket",
            containerFactory = "bidNotificationKafkaListenerContainerFactory")
    public void broadcastBid(String payload) throws JsonProcessingException {
        BidPlacedEvent event = objectMapper.readValue(payload, BidPlacedEvent.class);
        if (event.getBidId() == null) {
            throw new IllegalArgumentException("Bid event is missing its bid ID");
        }

        String processedKey = PROCESSED_BID_KEY_PREFIX + event.getBidId();
        if (redisTemplate.opsForValue().get(processedKey) != null) {
            log.debug("Skipping duplicate bid notification for bid {}", event.getBidId());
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

        Boolean marked = redisTemplate.opsForValue().setIfAbsent(processedKey, "1", DEDUPLICATION_TTL);
        if (marked == null) {
            throw new IllegalStateException("Could not record bid notification delivery");
        }
        if (!marked) {
            log.debug("Bid notification {} was concurrently marked as processed", event.getBidId());
        }
        log.info("Broadcast bid for auction {} at {}", event.getAuctionId(), event.getAmount());
    }
}
