package com.bidmesh.catalog.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically checks for scheduled auctions ready to start and active auctions past their end time.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AuctionLifecycleScheduler {

    private final AuctionCatalogService auctionCatalogService;

    @Scheduled(fixedDelay = 5000)
    public void syncAuctionLifecycle() {
        try {
            auctionCatalogService.processScheduledAuctionTransitions();
        } catch (Exception e) {
            log.error("Failed to process scheduled auction transitions", e);
        }
    }
}
