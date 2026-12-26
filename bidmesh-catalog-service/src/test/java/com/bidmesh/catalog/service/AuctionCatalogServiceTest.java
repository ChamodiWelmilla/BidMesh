package com.bidmesh.catalog.service;

import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.repository.ItemRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuctionCatalogServiceTest {

    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final S3Service s3Service = mock(S3Service.class);
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AuctionEventPublisher eventPublisher = mock(AuctionEventPublisher.class);

    private final AuctionCatalogService service = new AuctionCatalogService(
            auctionRepository, itemRepository, s3Service, redisTemplate, objectMapper, eventPublisher);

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
        verify(redisTemplate).delete("auction:11");
        verify(redisTemplate).delete("auction:12");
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
        verify(redisTemplate).delete("auction:20");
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
        verify(redisTemplate).delete("auction:21");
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
