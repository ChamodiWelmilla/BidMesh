package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.cache.AuctionStatusCache;
import com.bidmesh.bidding.messaging.AuctionChangedEvent;
import com.bidmesh.bidding.model.AuctionProjection;
import com.bidmesh.bidding.model.AuctionStatus;
import com.bidmesh.bidding.repository.AuctionRepository;
import com.bidmesh.bidding.repository.ProcessedEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuctionProjectionConsumerTest {
    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final ProcessedEventRepository processedEventRepository = mock(ProcessedEventRepository.class);
    private final AuctionStatusCache auctionStatusCache = mock(AuctionStatusCache.class);
    private final AuctionProjectionConsumer consumer =
            new AuctionProjectionConsumer(
                    auctionRepository,
                    processedEventRepository,
                    auctionStatusCache,
                    new ObjectMapper().findAndRegisterModules());

    @Test
    void appliesCompletedLifecycleEventToAuctionProjection() throws Exception {
        AuctionProjection projection = AuctionProjection.builder()
                .id(42L)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("125.00"))
                .status(AuctionStatus.ACTIVE)
                .catalogVersion(3)
                .build();
        when(auctionRepository.findById(42L)).thenReturn(Optional.of(projection));
        AuctionChangedEvent event = AuctionChangedEvent.builder()
                .auctionId(42L)
                .catalogVersion(4)
                .itemId(10L)
                .itemName("Camera")
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("125.00"))
                .startTime(LocalDateTime.now().minusHours(1))
                .endTime(LocalDateTime.now())
                .status(AuctionStatus.COMPLETED.name())
                .bidCount(2)
                .build();

        consumer.updateProjection(new ObjectMapper().findAndRegisterModules().writeValueAsString(event));

        assertEquals(AuctionStatus.COMPLETED, projection.getStatus());
        assertEquals(4, projection.getCatalogVersion());
        verify(auctionRepository).save(projection);
        verify(processedEventRepository).deleteForAuction("bidmesh-bidding-websocket", 42L);
        verify(auctionStatusCache).putStatus(42L, AuctionStatus.COMPLETED);
    }

    @Test
    void ignoresLifecycleEventWhenProjectionAlreadyHasThatVersion() throws Exception {
        AuctionProjection projection = AuctionProjection.builder()
                .id(42L)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("125.00"))
                .status(AuctionStatus.ACTIVE)
                .catalogVersion(4)
                .build();
        when(auctionRepository.findById(42L)).thenReturn(Optional.of(projection));
        AuctionChangedEvent event = AuctionChangedEvent.builder()
                .auctionId(42L)
                .catalogVersion(4)
                .startPrice(new BigDecimal("100.00"))
                .currentPrice(new BigDecimal("125.00"))
                .status(AuctionStatus.COMPLETED.name())
                .build();

        consumer.updateProjection(new ObjectMapper().findAndRegisterModules().writeValueAsString(event));

        assertEquals(AuctionStatus.ACTIVE, projection.getStatus());
        verify(auctionRepository, org.mockito.Mockito.never()).save(any(AuctionProjection.class));
        verify(processedEventRepository, never()).deleteForAuction(any(), any());
        verify(auctionStatusCache, never()).putStatus(any(), any());
    }
}
