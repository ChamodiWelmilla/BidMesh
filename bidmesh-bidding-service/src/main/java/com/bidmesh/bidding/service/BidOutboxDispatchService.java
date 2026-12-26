package com.bidmesh.bidding.service;

import com.bidmesh.bidding.model.BidOutboxEvent;
import com.bidmesh.bidding.repository.BidOutboxRepository;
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
public class BidOutboxDispatchService {
    private final BidOutboxRepository bidOutboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Transactional
    public void publishNextEvent() {
        BidOutboxEvent event = bidOutboxRepository.findNextPendingEventForUpdate().orElse(null);
        if (event == null) {
            return;
        }

        try {
            kafkaTemplate.send(event.getTopic(), event.getMessageKey(), event.getPayload())
                    .get(10, TimeUnit.SECONDS);
            event.setPublishedAt(LocalDateTime.now());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing bid outbox event", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Could not publish bid outbox event " + event.getId(), e);
        }
    }
}
