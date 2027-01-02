package com.bidmesh.bidding.service;

import com.bidmesh.bidding.cache.AuctionStatusCache;
import com.bidmesh.bidding.dto.BidHistoryResponse;
import com.bidmesh.bidding.dto.BidRequest;
import com.bidmesh.bidding.dto.BidResponse;
import com.bidmesh.bidding.messaging.BidPlacedEvent;
import com.bidmesh.bidding.model.AuctionProjection;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.model.Bid;
import com.bidmesh.bidding.model.BidOutboxEvent;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.BidOutboxRepository;
import com.bidmesh.bidding.repository.BidRepository;
import com.bidmesh.bidding.security.BidderPrincipal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class BiddingService {
    private static final String AUCTION_LOCK_KEY = "auction_lock:";
    private static final String BID_IDEMPOTENCY_LOCK_KEY = "bid_idempotency:";
    private static final String AUCTION_BIDS_TOPIC = "auction-bids";

    private final AuctionRepository auctionRepository;
    private final BidRepository bidRepository;
    private final BidOutboxRepository bidOutboxRepository;
    private final AuctionStatusCache auctionStatusCache;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;

    @Transactional(timeout = 15)
    public BidResponse placeBid(
            Long auctionId,
            BidRequest bidRequest,
            BidderPrincipal bidder,
            String idempotencyKey) {
        if (bidRequest.getAmount() == null) {
            throw new IllegalArgumentException("Bid amount is required");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 128 characters");
        }

        String normalizedIdempotencyKey = idempotencyKey.trim();
        if (normalizedIdempotencyKey.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 128 characters");
        }

        RLock idempotencyLock = redissonClient.getLock(
                BID_IDEMPOTENCY_LOCK_KEY + bidder.userId() + ":" + normalizedIdempotencyKey);
        RLock auctionLock = redissonClient.getLock(AUCTION_LOCK_KEY + auctionId);
        boolean idempotencyLockAcquired = false;
        boolean auctionLockAcquired = false;
        boolean releaseAfterTransaction = false;
        try {
            if (!idempotencyLock.tryLock(5, TimeUnit.SECONDS)) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Bid request is still processing; retry with the same Idempotency-Key");
            }
            idempotencyLockAcquired = true;

            Bid previousBid = bidRepository
                    .findByBidderIdAndIdempotencyKey(bidder.userId(), normalizedIdempotencyKey)
                    .orElse(null);
            if (previousBid != null) {
                if (!previousBid.getAuctionId().equals(auctionId)
                        || previousBid.getAmount().compareTo(bidRequest.getAmount()) != 0) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Idempotency-Key was already used with a different bid request");
                }
                return toBidResponse(previousBid);
            }

            AuctionStatus cachedStatus = auctionStatusCache.getStatus(auctionId).orElse(null);
            if (cachedStatus == AuctionStatus.COMPLETED || cachedStatus == AuctionStatus.CANCELLED) {
                throw new IllegalStateException("Auction is not active");
            }

            if (!auctionLock.tryLock(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Could not acquire lock for auction " + auctionId);
            }
            auctionLockAcquired = true;
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        unlockIfOwned(auctionLock);
                        unlockIfOwned(idempotencyLock);
                    }
                });
                releaseAfterTransaction = true;
            }

            AuctionProjection auction = getAuctionDetails(auctionId);
            LocalDateTime now = LocalDateTime.now();
            if (auction.isDeleted()) {
                throw new IllegalStateException("Auction is not active");
            }
            if (auction.getStatus() == AuctionStatus.SCHEDULED
                    || (auction.getStartTime() != null && now.isBefore(auction.getStartTime()))) {
                throw new IllegalStateException("Auction has not started yet");
            }
            if (auction.getStatus() != AuctionStatus.ACTIVE) {
                throw new IllegalStateException("Auction is not active");
            }
            if (auction.getEndTime() == null || !now.isBefore(auction.getEndTime())) {
                throw new IllegalStateException("Auction has already ended");
            }
            if (bidRequest.getAmount().compareTo(auction.getCurrentPrice()) <= 0) {
                throw new IllegalArgumentException(
                        "Bid amount must be higher than current price: "
                                + auction.getCurrentPrice().stripTrailingZeros().toPlainString());
            }

            LocalDateTime bidTime = LocalDateTime.now();
            Bid bid = bidRepository.saveAndFlush(Bid.builder()
                    .auctionId(auctionId)
                    .bidderId(bidder.userId())
                    .bidderUsername(bidder.username())
                    .itemName(auction.getItemName())
                    .amount(bidRequest.getAmount())
                    .bidTime(bidTime)
                    .idempotencyKey(normalizedIdempotencyKey)
                    .build());

            auction.setCurrentPrice(bid.getAmount());
            auction.setBidCount(auction.getBidCount() + 1);
            auctionRepository.saveAndFlush(auction);

            BidPlacedEvent event = BidPlacedEvent.builder()
                    .eventId("bid:" + bid.getId())
                    .bidId(bid.getId())
                    .auctionId(auctionId)
                    .bidderId(bidder.userId())
                    .bidderUsername(bidder.username())
                    .amount(bid.getAmount())
                    .bidTime(bidTime)
                    .bidCount(auction.getBidCount())
                    .build();
            saveBidEvent(event);
            return toBidResponse(bid);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while acquiring auction lock", e);
        } finally {
            if (!releaseAfterTransaction) {
                if (auctionLockAcquired) {
                    unlockIfOwned(auctionLock);
                }
                if (idempotencyLockAcquired) {
                    unlockIfOwned(idempotencyLock);
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public List<BidHistoryResponse> getBidHistory(Long bidderId) {
        return bidRepository.findByBidderIdOrderByBidTimeDesc(bidderId).stream()
                .map(bid -> BidHistoryResponse.builder()
                        .bidId(bid.getId())
                        .amount(bid.getAmount())
                        .bidTime(bid.getBidTime())
                        .auctionId(bid.getAuctionId())
                        .itemName(bid.getItemName())
                        .build())
                .toList();
    }

    private AuctionProjection getAuctionDetails(Long id) {
        AuctionProjection auction = auctionRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Auction not found: " + id));
        if (auction.isDeleted()) {
            throw new IllegalArgumentException("Auction not found: " + id);
        }
        return auction;
    }

    private void saveBidEvent(BidPlacedEvent event) {
        try {
            bidOutboxRepository.save(BidOutboxEvent.builder()
                    .auctionId(event.getAuctionId())
                    .topic(AUCTION_BIDS_TOPIC)
                    .messageKey(event.getAuctionId().toString())
                    .payload(objectMapper.writeValueAsString(event))
                    .createdAt(LocalDateTime.now())
                    .build());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize bid event for outbox", e);
        }

        private BidResponse toBidResponse(Bid bid) {
            return BidResponse.builder()
                    .id(bid.getId())
                    .amount(bid.getAmount())
                    .bidTime(bid.getBidTime())
                    .bidderUsername(bid.getBidderUsername())
                    .auctionId(bid.getAuctionId())
                    .build();
        }
    }

    private void unlockIfOwned(RLock lock) {
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
        }
    }
}
