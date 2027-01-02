package com.bidmesh.catalog.service;

import com.bidmesh.catalog.model.AuctionOutboxEvent;
import com.bidmesh.catalog.repository.AuctionOutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuctionOutboxDispatchServiceTest {
    private final AuctionOutboxRepository outboxRepository = mock(AuctionOutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
    private final AuctionOutboxDispatchService dispatchService =
            new AuctionOutboxDispatchService(outboxRepository, kafkaTemplate);

    @Test
    void marksOutboxEventPublishedAfterKafkaAcknowledges() {
        AuctionOutboxEvent event = AuctionOutboxEvent.builder()
                .id(1L)
                .topic("auction-lifecycle")
                .messageKey("42")
                .payload("{\"auctionId\":42}")
                .build();
        when(outboxRepository.findNextPendingEventForUpdate()).thenReturn(Optional.of(event));
        when(kafkaTemplate.send("auction-lifecycle", "42", "{\"auctionId\":42}"))
                .thenReturn(CompletableFuture.completedFuture(null));

        dispatchService.publishNextEvent();

        assertNotNull(event.getPublishedAt());
        verify(kafkaTemplate).send("auction-lifecycle", "42", "{\"auctionId\":42}");
    }

    @Test
    void leavesOutboxEventPendingWhenKafkaPublishFails() {
        AuctionOutboxEvent event = AuctionOutboxEvent.builder()
                .id(2L)
                .topic("auction-lifecycle")
                .messageKey("42")
                .payload("{\"auctionId\":42}")
                .build();
        when(outboxRepository.findNextPendingEventForUpdate()).thenReturn(Optional.of(event));
        when(kafkaTemplate.send("auction-lifecycle", "42", "{\"auctionId\":42}"))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Kafka unavailable")));

        assertThrows(IllegalStateException.class, dispatchService::publishNextEvent);

        org.junit.jupiter.api.Assertions.assertNull(event.getPublishedAt());
    }
}
