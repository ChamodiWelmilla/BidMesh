package com.bidmesh.catalog.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuctionOutboxPublisher {
    private final AuctionOutboxDispatchService dispatchService;

    @Scheduled(fixedDelay = 1000)
    public void publishPendingEvent() {
        try {
            dispatchService.publishNextEvent();
        } catch (RuntimeException e) {
            log.error("Failed to publish pending auction outbox event; it will be retried", e);
        }
    }
}
