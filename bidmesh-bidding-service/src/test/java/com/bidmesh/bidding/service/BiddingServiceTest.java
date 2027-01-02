package com.bidmesh.bidding.service;

import com.bidmesh.bidding.cache.AuctionStatusCache;
import com.bidmesh.bidding.dto.BidRequest;
import com.bidmesh.bidding.dto.BidResponse;
import com.bidmesh.bidding.model.AuctionProjection;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.model.Bid;
import com.bidmesh.bidding.model.BidOutboxEvent;
import com.bidmesh.bidding.messaging.BidPlacedEvent;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.BidRepository;
import com.bidmesh.bidding.repository.BidOutboxRepository;
import com.bidmesh.bidding.security.BidderPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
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
    private final BidOutboxRepository bidOutboxRepository = mock(BidOutboxRepository.class);
    private final AuctionStatusCache auctionStatusCache = mock(AuctionStatusCache.class);
    private final RedissonClient redissonClient = mock(RedissonClient.class);
    private final RLock idempotencyLock = mock(RLock.class);
    private final RLock rLock = mock(RLock.class);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private final BiddingService service = new BiddingService(
            auctionRepository, bidRepository, bidOutboxRepository, auctionStatusCache, redissonClient, objectMapper);

    private final BidderPrincipal bidder = new BidderPrincipal(7L, "bidder@example.com", "bidder");

    @BeforeEach
    void setUp() {
        when(auctionStatusCache.getStatus(anyLong())).thenReturn(Optional.empty());
        when(redissonClient.getLock(anyString())).thenAnswer(invocation ->
                invocation.<String>getArgument(0).startsWith("bid_idempotency:")
                        ? idempotencyLock
                        : rLock);
        when(idempotencyLock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(idempotencyLock.isHeldByCurrentThread()).thenReturn(true);
        when(rLock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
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
                () -> service.placeBid(1L, req, bidder, "scheduled-bid"));

        assertEquals("Auction has not started yet", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsBidWhenLockCannotBeAcquired() throws Exception {
        when(rLock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(false);

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(1L, req, bidder, "locked-bid"));

        assertEquals("Could not acquire lock for auction 1", ex.getMessage());
        verify(auctionRepository, never()).findById(1L);
        verify(idempotencyLock).unlock();
        verify(rLock, never()).unlock();
    }

    @Test
    void asksClientToRetryWithSameKeyWhenThatRequestIsStillProcessing() throws Exception {
        when(idempotencyLock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(false);
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.placeBid(1L, req, bidder, "in-progress-bid"));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
        verify(bidRepository, never()).findByBidderIdAndIdempotencyKey(anyLong(), anyString());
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
                () -> service.placeBid(2L, req, bidder, "early-bid"));

        assertEquals("Auction has not started yet", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsBidWhenProjectionIsActiveButAuctionEndTimeHasPassed() {
        AuctionProjection expired = AuctionProjection.builder()
                .id(3L)
                .status(AuctionStatus.ACTIVE)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().minusHours(2))
                .endTime(LocalDateTime.now().minusSeconds(10))
                .build();
        when(auctionRepository.findById(3L)).thenReturn(Optional.of(expired));
        when(auctionStatusCache.getStatus(3L)).thenReturn(Optional.of(AuctionStatus.ACTIVE));

        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("120.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(3L, req, bidder, "expired-bid"));

        assertEquals("Auction has already ended", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
        verify(auctionRepository, never()).saveAndFlush(any(AuctionProjection.class));
        verify(bidOutboxRepository, never()).save(any());
    }

    @Test
    void rejectsBidFromRedisTerminalStatusWithoutLoadingProjection() {
        when(auctionStatusCache.getStatus(8L)).thenReturn(Optional.of(AuctionStatus.COMPLETED));
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("125.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(8L, req, bidder, "redis-ended"));

        assertEquals("Auction is not active", ex.getMessage());
        verify(auctionRepository, never()).findById(8L);
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsBidWhenAuctionProjectionHasNoEndTime() {
        AuctionProjection projectionWithoutEndTime = AuctionProjection.builder()
                .id(7L)
                .itemName("Camera")
                .status(AuctionStatus.ACTIVE)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().minusMinutes(5))
                .build();
        when(auctionRepository.findById(7L)).thenReturn(Optional.of(projectionWithoutEndTime));
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("125.00"));

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.placeBid(7L, req, bidder, "missing-end-time"));

        assertEquals("Auction has already ended", ex.getMessage());
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void acceptsBidWhenAuctionIsActiveWithinWindow() throws Exception {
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
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("125.00"));

        BidResponse response = service.placeBid(4L, req, bidder, "accepted-bid");

        assertEquals(99L, response.getId());
        assertEquals(new BigDecimal("125.00"), response.getAmount());
        org.mockito.ArgumentCaptor<BidOutboxEvent> outboxCaptor =
                org.mockito.ArgumentCaptor.forClass(BidOutboxEvent.class);
        verify(bidOutboxRepository).save(outboxCaptor.capture());
        BidPlacedEvent publishedEvent = objectMapper.readValue(
                outboxCaptor.getValue().getPayload(), BidPlacedEvent.class);
        assertEquals("bid:99", publishedEvent.getEventId());
        org.mockito.ArgumentCaptor<Bid> bidCaptor = org.mockito.ArgumentCaptor.forClass(Bid.class);
        verify(bidRepository).saveAndFlush(bidCaptor.capture());
        assertEquals("accepted-bid", bidCaptor.getValue().getIdempotencyKey());
    }

    @Test
    void returnsOriginalBidForRepeatedIdempotencyKey() {
        Bid previousBid = Bid.builder()
                .id(101L)
                .auctionId(6L)
                .bidderId(bidder.userId())
                .bidderUsername(bidder.username())
                .amount(new BigDecimal("125.00"))
                .bidTime(LocalDateTime.now().minusMinutes(1))
                .build();
        when(bidRepository.findByBidderIdAndIdempotencyKey(bidder.userId(), "retry-bid"))
                .thenReturn(Optional.of(previousBid));
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("125.00"));

        BidResponse response = service.placeBid(6L, req, bidder, "retry-bid");

        assertEquals(101L, response.getId());
        assertEquals(new BigDecimal("125.00"), response.getAmount());
        verify(auctionRepository, never()).findById(6L);
        verify(bidRepository, never()).saveAndFlush(any());
        verify(bidOutboxRepository, never()).save(any());
    }

    @Test
    void rejectsReusingIdempotencyKeyForDifferentRequest() {
        Bid previousBid = Bid.builder()
                .id(102L)
                .auctionId(6L)
                .bidderId(bidder.userId())
                .amount(new BigDecimal("125.00"))
                .build();
        when(bidRepository.findByBidderIdAndIdempotencyKey(bidder.userId(), "retry-bid"))
                .thenReturn(Optional.of(previousBid));
        BidRequest req = new BidRequest();
        req.setAmount(new BigDecimal("130.00"));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.placeBid(6L, req, bidder, "retry-bid"));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(auctionRepository, never()).findById(6L);
        verify(bidRepository, never()).saveAndFlush(any());
    }

    @Test
    void releasesLockAfterTransactionCompletion() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            AuctionProjection active = AuctionProjection.builder()
                    .id(5L)
                    .itemName("Camera")
                    .status(AuctionStatus.ACTIVE)
                    .startPrice(new BigDecimal("100.00"))
                    .currentPrice(new BigDecimal("100.00"))
                    .startTime(LocalDateTime.now().minusMinutes(5))
                    .endTime(LocalDateTime.now().plusHours(1))
                    .build();
            when(auctionRepository.findById(5L)).thenReturn(Optional.of(active));
            when(bidRepository.saveAndFlush(any(Bid.class))).thenAnswer(inv -> {
                Bid bid = inv.getArgument(0);
                bid.setId(100L);
                return bid;
            });
            when(auctionRepository.saveAndFlush(any(AuctionProjection.class)))
                    .thenAnswer(inv -> inv.getArgument(0));
            BidRequest req = new BidRequest();
            req.setAmount(new BigDecimal("125.00"));

            service.placeBid(5L, req, bidder, "transaction-bid");

            verify(rLock, never()).unlock();
            verify(idempotencyLock, never()).unlock();
            for (TransactionSynchronization synchronization
                    : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }
            verify(rLock).unlock();
            verify(idempotencyLock).unlock();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
