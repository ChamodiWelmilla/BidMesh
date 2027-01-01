package com.bidmesh.catalog.service;

import com.bidmesh.catalog.cache.AuctionItemDetails;
import com.bidmesh.catalog.cache.AuctionItemDetailsCache;
import com.bidmesh.catalog.repository.AuctionCatalogProjection;
import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.repository.ItemRepository;
import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import com.bidmesh.catalog.model.Item;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuctionCatalogService {

    private final AuctionRepository auctionRepository;
    private final ItemRepository itemRepository;
    private final AuctionItemDetailsCache itemDetailsCache;
    private final S3Service s3Service;
    private final AuctionEventPublisher eventPublisher;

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
        AuctionCatalogProjection projection = auctionRepository.findCatalogProjectionById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Auction not found"));
        if (projection.isDeleted()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Auction not found");
        }

        Map<Long, AuctionItemDetails> itemDetails = itemDetailsCache.getForItemIds(List.of(projection.getItemId()));
        return toAuction(projection, itemDetails.get(projection.getItemId()));
    }

    public List<Auction> getAllAuctions() {
        List<AuctionCatalogProjection> projections = auctionRepository.findAllCatalogProjectionsByDeletedFalse();
        Map<Long, AuctionItemDetails> itemDetails = itemDetailsCache.getForItemIds(
                projections.stream().map(AuctionCatalogProjection::getItemId).toList());
        return projections.stream()
                .map(projection -> toAuction(projection, itemDetails.get(projection.getItemId())))
                .toList();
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
        return saved;
    }

    private Auction toAuction(AuctionCatalogProjection projection, AuctionItemDetails itemDetails) {
        Item item = Item.builder()
                .id(projection.getItemId())
                .name(itemDetails.name())
                .description(itemDetails.description())
                .category(projection.getItemCategory())
                .imageUrl(itemDetails.imageUrl())
                .build();

        return Auction.builder()
                .id(projection.getId())
                .item(item)
                .startPrice(projection.getStartPrice())
                .currentPrice(projection.getCurrentPrice())
                .startTime(projection.getStartTime())
                .endTime(projection.getEndTime())
                .status(projection.getStatus())
                .creatorId(projection.getCreatorId())
                .creatorUsername(projection.getCreatorUsername())
                .bidCount(projection.getBidCount())
                .deleted(projection.isDeleted())
                .version(projection.getVersion())
                .build();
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
    }
}
