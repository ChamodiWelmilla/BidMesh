package com.bidmesh.catalog.service;

import com.bidmesh.catalog.cache.AuctionItemDetails;
import com.bidmesh.catalog.cache.AuctionItemDetailsCache;
import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.AuctionCatalogProjection;
import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.repository.ItemRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuctionCatalogServiceTest {

    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final AuctionItemDetailsCache itemDetailsCache = mock(AuctionItemDetailsCache.class);
    private final S3Service s3Service = mock(S3Service.class);
    private final AuctionEventPublisher eventPublisher = mock(AuctionEventPublisher.class);

    private final AuctionCatalogService service = new AuctionCatalogService(
            auctionRepository, itemRepository, itemDetailsCache, s3Service, eventPublisher);

    @Test
    void createAuctionMarksScheduledWithoutPublishingToKafkaWhenStartIsAtLeast12HoursAhead() {
        Item item = Item.builder().id(10L).name("Watch").build();
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));
        when(auctionRepository.saveAndFlush(any(Auction.class))).thenAnswer(inv -> {
            Auction a = inv.getArgument(0);
            a.setId(1L);
            return a;
        });

        LocalDateTime futureStart = LocalDateTime.now().plusHours(12).plusMinutes(5);
        LocalDateTime futureEnd = futureStart.plusHours(24);
        Auction input = Auction.builder()
                .startPrice(new BigDecimal("100.00"))
                .startTime(futureStart)
                .endTime(futureEnd)
                .build();

        Auction created = service.createAuction(input, 5L, "admin", 10L);

        assertEquals(AuctionStatus.SCHEDULED, created.getStatus());
        verify(eventPublisher, never()).publish(any(), anyBoolean());
    }

    @Test
    void createAuctionRejectsStartTimeLessThan12HoursInFuture() {
        Item item = Item.builder().id(10L).name("Watch").build();
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));

        Auction input = Auction.builder()
                .startPrice(new BigDecimal("100.00"))
                .startTime(LocalDateTime.now().plusHours(11))
                .endTime(LocalDateTime.now().plusHours(24))
                .build();

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.createAuction(input, 5L, "admin", 10L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(auctionRepository, never()).saveAndFlush(any());
        verify(eventPublisher, never()).publish(any(), anyBoolean());
    }

    @Test
    void createAuctionRejectsMissingStartTime() {
        Item item = Item.builder().id(10L).name("Watch").build();
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));

        Auction input = Auction.builder()
                .startPrice(new BigDecimal("100.00"))
                .endTime(LocalDateTime.now().plusHours(1))
                .build();

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.createAuction(input, 5L, "admin", 10L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(auctionRepository, never()).saveAndFlush(any());
    }

    @Test
    void createAuctionRejectsInvalidTimeWindow() {
        Item item = Item.builder().id(10L).name("Watch").build();
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));

        LocalDateTime start = LocalDateTime.now().plusHours(13);
        Auction input = Auction.builder()
                .startPrice(new BigDecimal("100.00"))
                .startTime(start)
                .endTime(start.minusMinutes(10))
                .build();

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.createAuction(input, 5L, "admin", 10L));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(auctionRepository, never()).saveAndFlush(any());
    }

    @Test
    void schedulerActivatesDueScheduledAuctionsAndCompletesExpiredActiveOnes() {
        Auction dueToStart = Auction.builder()
                .id(11L)
                .status(AuctionStatus.SCHEDULED)
                .startTime(LocalDateTime.now().minusMinutes(1))
                .endTime(LocalDateTime.now().plusHours(1))
                .build();
        Auction dueToEnd = Auction.builder()
                .id(12L)
                .status(AuctionStatus.ACTIVE)
                .startTime(LocalDateTime.now().minusHours(2))
                .endTime(LocalDateTime.now().minusMinutes(1))
                .build();

        when(auctionRepository.findAllByDeletedFalseAndStatusAndStartTimeLessThanEqual(
                any(), any(LocalDateTime.class)))
                .thenReturn(List.of(dueToStart));
        when(auctionRepository.findAllByDeletedFalseAndStatusAndEndTimeLessThanEqual(
                any(), any(LocalDateTime.class)))
                .thenReturn(List.of(dueToEnd));
        when(auctionRepository.saveAndFlush(any(Auction.class))).thenAnswer(inv -> inv.getArgument(0));

        service.processScheduledAuctionTransitions();

        assertEquals(AuctionStatus.ACTIVE, dueToStart.getStatus());
        assertEquals(AuctionStatus.COMPLETED, dueToEnd.getStatus());
        verify(eventPublisher).publish(dueToStart, false);
        verify(eventPublisher).publish(dueToEnd, false);
    }

    @Test
    void getAuctionDetailsCombinesPostgresAuctionDataWithCachedItemDetails() {
        AuctionCatalogProjection projection = mock(AuctionCatalogProjection.class);
        when(projection.getId()).thenReturn(13L);
        when(projection.getItemId()).thenReturn(10L);
        when(projection.getItemCategory()).thenReturn("Accessories");
        when(projection.getCurrentPrice()).thenReturn(new BigDecimal("125.00"));
        when(projection.getBidCount()).thenReturn(4L);
        when(projection.isDeleted()).thenReturn(false);
        when(auctionRepository.findCatalogProjectionById(13L)).thenReturn(Optional.of(projection));
        when(itemDetailsCache.getForItemIds(anyList())).thenReturn(Map.of(
                10L, new AuctionItemDetails("Camera", "Digital camera", "https://cdn.example.com/camera.jpg")));

        Auction auction = service.getAuctionDetails(13L);

        assertEquals(new BigDecimal("125.00"), auction.getCurrentPrice());
        assertEquals(4L, auction.getBidCount());
        assertEquals("Camera", auction.getItem().getName());
        assertEquals("Digital camera", auction.getItem().getDescription());
        assertEquals("https://cdn.example.com/camera.jpg", auction.getItem().getImageUrl());
        assertEquals("Accessories", auction.getItem().getCategory());
        verify(auctionRepository).findCatalogProjectionById(13L);
    }

    @Test
    void getAllAuctionsCombinesPostgresAuctionDataWithCachedItemDetails() {
        AuctionCatalogProjection projection = mock(AuctionCatalogProjection.class);
        when(projection.getId()).thenReturn(14L);
        when(projection.getItemId()).thenReturn(11L);
        when(projection.getItemCategory()).thenReturn("Electronics");
        when(projection.getCurrentPrice()).thenReturn(new BigDecimal("200.00"));
        when(projection.isDeleted()).thenReturn(false);
        when(auctionRepository.findAllCatalogProjectionsByDeletedFalse()).thenReturn(List.of(projection));
        when(itemDetailsCache.getForItemIds(anyList())).thenReturn(Map.of(
                11L, new AuctionItemDetails("Headphones", "Wireless headphones", null)));

        List<Auction> auctions = service.getAllAuctions();

        assertEquals(1, auctions.size());
        assertEquals(new BigDecimal("200.00"), auctions.get(0).getCurrentPrice());
        assertEquals("Headphones", auctions.get(0).getItem().getName());
        assertEquals("Wireless headphones", auctions.get(0).getItem().getDescription());
        assertEquals("Electronics", auctions.get(0).getItem().getCategory());
    }

    @Test
    void deleteScheduledAuctionDoesNotPublishToKafka() {
        Auction scheduled = Auction.builder()
                .id(20L)
                .status(AuctionStatus.SCHEDULED)
                .bidCount(0)
                .deleted(false)
                .build();
        when(auctionRepository.findById(20L)).thenReturn(Optional.of(scheduled));
        when(auctionRepository.saveAndFlush(any(Auction.class))).thenAnswer(inv -> inv.getArgument(0));

        service.deleteAuction(20L);

        assertTrue(scheduled.isDeleted());
        assertEquals(AuctionStatus.CANCELLED, scheduled.getStatus());
        verify(eventPublisher, never()).publish(any(), anyBoolean());
    }

    @Test
    void deleteActiveAuctionWithZeroBidsPublishesTombstoneToKafka() {
        Auction active = Auction.builder()
                .id(21L)
                .status(AuctionStatus.ACTIVE)
                .bidCount(0)
                .deleted(false)
                .build();
        when(auctionRepository.findById(21L)).thenReturn(Optional.of(active));
        when(auctionRepository.saveAndFlush(any(Auction.class))).thenAnswer(inv -> inv.getArgument(0));

        service.deleteAuction(21L);

        assertTrue(active.isDeleted());
        assertEquals(AuctionStatus.CANCELLED, active.getStatus());
        verify(eventPublisher).publish(active, true);
    }

    @Test
    void createAuctionRejectsDuplicateAuctionForSameItem() {
        Item item = Item.builder().id(10L).name("Watch").build();
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));
        when(auctionRepository.existsByItemId(10L)).thenReturn(true);

        LocalDateTime futureStart = LocalDateTime.now().plusHours(13);
        Auction input = Auction.builder()
                .startPrice(new BigDecimal("100.00"))
                .startTime(futureStart)
                .endTime(futureStart.plusHours(24))
                .build();

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.createAuction(input, 5L, "admin", 10L));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(auctionRepository, never()).saveAndFlush(any());
        verify(eventPublisher, never()).publish(any(), anyBoolean());
    }
}
