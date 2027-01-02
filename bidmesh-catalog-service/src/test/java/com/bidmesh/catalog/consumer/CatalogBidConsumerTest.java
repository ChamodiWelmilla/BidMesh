package com.bidmesh.catalog.consumer;

import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.repository.AuctionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogBidConsumerTest {
    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final CatalogBidConsumer consumer =
            new CatalogBidConsumer(auctionRepository, new ObjectMapper().findAndRegisterModules());

    @Test
    void appliesValidBidEventToAuction() throws Exception {
        Auction auction = Auction.builder()
                .id(7L)
                .currentPrice(new BigDecimal("100.00"))
                .bidCount(1)
                .build();
        when(auctionRepository.findById(7L)).thenReturn(Optional.of(auction));

        consumer.handleBidPlacedEvent("""
                {"bidId":42,"auctionId":7,"amount":125.00,"bidCount":2}
                """);

        assertEquals(new BigDecimal("125.00"), auction.getCurrentPrice());
        assertEquals(2, auction.getBidCount());
        verify(auctionRepository).save(auction);
    }

    @Test
    void rejectsMalformedBidEventBeforeDatabaseAccess() {
        assertThrows(
                IllegalArgumentException.class,
                () -> consumer.handleBidPlacedEvent("{\"auctionId\":7,\"amount\":125.00}"));

        verify(auctionRepository, never()).findById(7L);
    }
}
