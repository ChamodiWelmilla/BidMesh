package com.bidmesh.catalog.service;

import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.repository.ItemRepository;
import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import com.bidmesh.catalog.model.Item;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuctionCatalogService {

    private final AuctionRepository auctionRepository;
    private final ItemRepository itemRepository;
    private final S3Service s3Service;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final AuctionEventPublisher eventPublisher;

    private static final String AUCTION_CACHE_KEY = "auction:";
    private static final long MIN_SCHEDULE_LEAD_HOURS = 12;

    @Transactional
    public Auction createAuction(Auction auction, Long creatorId, String creatorUsername, Long itemId) {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found"));
        if (auctionRepository.existsByItemId(itemId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An auction already exists for this item");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime minStartTime = now.plusHours(MIN_SCHEDULE_LEAD_HOURS);
        LocalDateTime startTime = auction.getStartTime();
        LocalDateTime endTime = auction.getEndTime();
        if (startTime == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Start time is required");
        }
        if (startTime.isBefore(minStartTime)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Start time must be at least " + MIN_SCHEDULE_LEAD_HOURS + " hours in the future");
        }
        if (endTime == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "End time is required");
        }
        if (!endTime.isAfter(startTime)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "End time must be after start time");
        }

        auction.setItem(item);
        auction.setCreatorId(creatorId);
        auction.setCreatorUsername(creatorUsername);
        auction.setStartTime(startTime);
        auction.setEndTime(endTime);
        auction.setCurrentPrice(auction.getStartPrice());
        auction.setStatus(AuctionStatus.SCHEDULED);
        auction.setBidCount(0);
        auction.setDeleted(false);

        return auctionRepository.saveAndFlush(auction);
    }

    public Auction getAuctionDetails(Long id) {
        String key = AUCTION_CACHE_KEY + id;
        Object cachedData = redisTemplate.opsForValue().get(key);

        if (cachedData != null) {
            try {
                log.info("Auction {} retrieved from Redis cache", id);
                Auction cachedAuction = objectMapper.convertValue(cachedData, Auction.class);
                if (!cachedAuction.isDeleted()) {
                    return cachedAuction;
                }
            } catch (Exception e) {
                log.warn("Failed to convert cached data for auction {}, falling back to DB", id, e);
            }
        }

        log.info("Auction {} not in cache, fetching from PostgreSQL", id);
        Auction auction = auctionRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Auction not found"));
        if (auction.isDeleted()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Auction not found");
        }

        redisTemplate.opsForValue().set(key, auction, 10, TimeUnit.MINUTES);
        return auction;
    }

    public List<Auction> getAllAuctions() {
        return auctionRepository.findAllByDeletedFalse();
    }

    /**
     * Activates scheduled auctions whose start time has arrived and completes active auctions past their end time.
     */
    @Transactional
    public void processScheduledAuctionTransitions() {
        LocalDateTime now = LocalDateTime.now();

        List<Auction> dueToStart = auctionRepository
                .findAllByDeletedFalseAndStatusAndStartTimeLessThanEqual(AuctionStatus.SCHEDULED, now);
        for (Auction auction : dueToStart) {
            AuctionStatus nextStatus = auction.getEndTime() != null && !auction.getEndTime().isAfter(now)
                    ? AuctionStatus.COMPLETED
                    : AuctionStatus.ACTIVE;
            transitionAuctionStatus(auction, nextStatus);
            log.info("Scheduler transitioned auction {} from SCHEDULED to {}", auction.getId(), nextStatus);
        }

        List<Auction> dueToEnd = auctionRepository
                .findAllByDeletedFalseAndStatusAndEndTimeLessThanEqual(AuctionStatus.ACTIVE, now);
        for (Auction auction : dueToEnd) {
            transitionAuctionStatus(auction, AuctionStatus.COMPLETED);
            log.info("Scheduler transitioned auction {} from ACTIVE to COMPLETED", auction.getId());
        }
    }

    private Auction transitionAuctionStatus(Auction auction, AuctionStatus newStatus) {
        auction.setStatus(newStatus);
        Auction saved = auctionRepository.saveAndFlush(auction);
        eventPublisher.publish(saved, false);
        redisTemplate.delete(AUCTION_CACHE_KEY + saved.getId());
        return saved;
    }

    @Transactional
    public void deleteAuction(Long id) {
        Auction auction = auctionRepository.findById(id).orElseThrow(() -> new RuntimeException("Auction not found"));
        if (auction.isDeleted()) {
            throw new RuntimeException("Auction not found");
        }
        if (auction.getBidCount() > 0) {
            throw new RuntimeException("Cannot delete an auction that has bids.");
        }
        
        if (auction.getItem() != null && auction.getItem().getImageUrl() != null) {
            s3Service.deleteImageFromS3(auction.getItem().getImageUrl());
        }
        
        boolean wasPublished = auction.getStatus() != AuctionStatus.SCHEDULED;
        auction.setDeleted(true);
        auction.setStatus(AuctionStatus.CANCELLED);
        auction = auctionRepository.saveAndFlush(auction);
        if (wasPublished) {
            eventPublisher.publish(auction, true);
        }
        redisTemplate.delete(AUCTION_CACHE_KEY + id);
    }
}
