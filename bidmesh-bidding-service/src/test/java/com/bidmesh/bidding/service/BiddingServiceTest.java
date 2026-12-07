package com.bidmesh.bidding.service;

import com.bidmesh.bidding.dto.BidRequest;
import com.bidmesh.bidding.dto.BidResponse;
import com.bidmesh.bidding.model.AuctionProjection;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.model.Bid;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.BidRepository;
import com.bidmesh.bidding.security.BidderPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiddingServiceTest {

    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final BidRepository bidRepository = mock(BidRepository.class);
    private final RedissonClient redissonClient = mock(RedissonClient.class);
    private final RLock rLock = mock(RLock.class);
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private final BiddingService service = new BiddingService(
            auctionRepository, bidRepository, redissonClient, redisTemplate, kafkaTemplate, objectMapper);

    private final BidderPrincipal bidder = new BidderPrincipal(7L, "bidder@example.com", "bidder");

    @BeforeEach
    void setUp() throws Exception {
        when(redissonClient.getLock(anyString())).thenReturn(rLock);
        when(rLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
    }

    @Test
    void rejectsBidWhenAuctionIsScheduled() {
        AuctionProjection scheduled = AuctionProjection.builder()
                .id(1L)
                .status(AuctionStatus.SCHEDULED)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().plusHours(1))
                .endTime(LocalDateTime.now().plusHours(5))
                .build();
        when(auctionRepository.findById(1L)).thenReturn(Optional.of(scheduled));

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(1L, req, bidder));

        assertEquals("Auction has not started yet", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsBidWhenActiveAuctionIsBeforeStartTime() {
        AuctionProjection notStartedYet = AuctionProjection.builder()
                .id(2L)
                .status(AuctionStatus.ACTIVE)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().plusMinutes(10))
                .endTime(LocalDateTime.now().plusHours(2))
                .build();
        when(auctionRepository.findById(2L)).thenReturn(Optional.of(notStartedYet));

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(2L, req, bidder));

        assertEquals("Auction has not started yet", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsBidWhenActiveAuctionIsPastEndTime() {
        AuctionProjection expired = AuctionProjection.builder()
                .id(3L)
                .status(AuctionStatus.ACTIVE)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().minusHours(2))
                .endTime(LocalDateTime.now().minusSeconds(10))
                .build();
        when(auctionRepository.findById(3L)).thenReturn(Optional.of(expired));

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(3L, req, bidder));

        assertEquals("Auction has already ended", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void acceptsBidWhenAuctionIsActiveWithinWindow() {
        AuctionProjection active = AuctionProjection.builder()
                .id(4L)
                .itemName("Camera")
                .status(AuctionStatus.ACTIVE)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().minusMinutes(5))
                .endTime(LocalDateTime.now().plusHours(1))
                .build();
        when(auctionRepository.findById(4L)).thenReturn(Optional.of(active));
        when(bidRepository.saveAndFlush(any(Bid.class))).thenAnswer(inv -> {
            Bid b = inv.getArgument(0);
            b.setId(99L);
            return b;
        });
        when(auctionRepository.saveAndFlush(any(AuctionProjection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("125.00"));

        BidResponse response = service.placeBid(4L, req, bidder);

        assertEquals(99L, response.getId());
        assertEquals(new BigDecimal("125.00"), response.getAmount());
        verify(redisTemplate).delete("auction:4");
    }
}
