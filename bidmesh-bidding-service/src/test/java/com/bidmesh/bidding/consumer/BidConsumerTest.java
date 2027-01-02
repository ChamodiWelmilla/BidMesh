package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.dto.BidNotification;
import com.bidmesh.bidding.messaging.BidPlacedEvent;
import com.bidmesh.bidding.model.AuctionProjection;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.ProcessedEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BidConsumerTest {
    private final ObjectMapper objectMapper = mock(ObjectMapper.class);
    private final SimpMessagingTemplate messagingTemplate = mock(SimpMessagingTemplate.class);
    private final ProcessedEventRepository processedEventRepository = mock(ProcessedEventRepository.class);
    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final BidConsumer consumer =
            new BidConsumer(objectMapper, messagingTemplate, processedEventRepository, auctionRepository);

    @Test
    void broadcastsABidOnlyOnceWhenKafkaRedeliversIt() throws Exception {
        String payload = "{\"bidId\":42}";
        BidPlacedEvent event = BidPlacedEvent.builder()
                .eventId("event-42")
                .bidId(42L)
                .auctionId(7L)
                .bidderId(3L)
                .bidderUsername("bidder")
                .amount(new BigDecimal("125.00"))
                .bidTime(LocalDateTime.now())
                .bidCount(1)
                .build();
        when(objectMapper.readValue(payload, BidPlacedEvent.class)).thenReturn(event);
        when(processedEventRepository.insertIfAbsent("bidmesh-bidding-websocket", "event-42", 7L))
                .thenReturn(1, 0);

        consumer.broadcastBid(payload);
        consumer.broadcastBid(payload);

        var ordered = inOrder(processedEventRepository, messagingTemplate);
        org.mockito.ArgumentCaptor<BidNotification> notificationCaptor =
                org.mockito.ArgumentCaptor.forClass(BidNotification.class);
        ordered.verify(processedEventRepository).insertIfAbsent("bidmesh-bidding-websocket", "event-42", 7L);
        ordered.verify(messagingTemplate).convertAndSend(eq("/topic/auction/7"), notificationCaptor.capture());
        assertEquals(42L, notificationCaptor.getValue().getBidId());
        ordered.verify(processedEventRepository).insertIfAbsent("bidmesh-bidding-websocket", "event-42", 7L);
        verify(messagingTemplate, times(1)).convertAndSend(eq("/topic/auction/7"), any(Object.class));
    }

    @Test
    void failsIfEventHasNoBidId() throws Exception {
        String payload = "{}";
        when(objectMapper.readValue(payload, BidPlacedEvent.class)).thenReturn(new BidPlacedEvent());

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> consumer.broadcastBid(payload));

        verify(processedEventRepository, never()).insertIfAbsent(any(), any(), any());
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void propagatesBroadcastFailureAfterInsertingEventMarker() throws Exception {
        String payload = "{\"bidId\":42}";
        BidPlacedEvent event = BidPlacedEvent.builder()
                .eventId("event-42")
                .bidId(42L)
                .auctionId(7L)
                .amount(new BigDecimal("125.00"))
                .bidderUsername("bidder")
                .bidTime(LocalDateTime.now())
                .bidCount(1)
                .build();
        when(objectMapper.readValue(payload, BidPlacedEvent.class)).thenReturn(event);
        when(processedEventRepository.insertIfAbsent("bidmesh-bidding-websocket", "event-42", 7L)).thenReturn(1);
        doThrow(new IllegalStateException("websocket send failed"))
                .when(messagingTemplate).convertAndSend(eq("/topic/auction/7"), any(Object.class));

        Assertions.assertThrows(
                IllegalStateException.class, () -> consumer.broadcastBid(payload));

        var ordered = inOrder(processedEventRepository, messagingTemplate);
        ordered.verify(processedEventRepository).insertIfAbsent("bidmesh-bidding-websocket", "event-42", 7L);
        ordered.verify(messagingTemplate).convertAndSend(eq("/topic/auction/7"), any(Object.class));
    }

    @Test
    void skipsLateBidEventsForCompletedAuctions() throws Exception {
        String payload = "{\"bidId\":42}";
        BidPlacedEvent event = BidPlacedEvent.builder()
                .eventId("event-42")
                .bidId(42L)
                .auctionId(7L)
                .amount(new BigDecimal("125.00"))
                .bidderUsername("bidder")
                .bidTime(LocalDateTime.now())
                .bidCount(1)
                .build();
        when(objectMapper.readValue(payload, BidPlacedEvent.class)).thenReturn(event);
        when(auctionRepository.findById(7L)).thenReturn(java.util.Optional.of(AuctionProjection.builder()
                .id(7L)
                .status(AuctionStatus.COMPLETED)
                .build()));

        consumer.broadcastBid(payload);

        verify(processedEventRepository).deleteForAuction("bidmesh-bidding-websocket", 7L);
        verify(processedEventRepository, never()).insertIfAbsent(any(), any(), any());
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }
}
