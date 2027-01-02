package com.bidmesh.catalog.service;

import com.bidmesh.catalog.model.AuctionOutboxEvent;
import com.bidmesh.catalog.repository.AuctionOutboxRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@RequiredArgsConstructor
public class AuctionOutboxDispatchService {
    private final AuctionOutboxRepository auctionOutboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Transactional
    public void publishNextEvent() {
        AuctionOutboxEvent event = auctionOutboxRepository.findNextPendingEventForUpdate().orElse(null);
        if (event == null) {
            return;
        }

        try {
            kafkaTemplate.send(event.getTopic(), event.getMessageKey(), event.getPayload())
                    .get(10, TimeUnit.SECONDS);
            event.setPublishedAt(LocalDateTime.now());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing auction outbox event", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Could not publish auction outbox event " + event.getId(), e);
        }
    }
}
