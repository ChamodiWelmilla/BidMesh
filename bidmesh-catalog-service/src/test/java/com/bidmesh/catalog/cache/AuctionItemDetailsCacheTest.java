package com.bidmesh.catalog.cache;

import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.ItemRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuctionItemDetailsCacheTest {
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final AuctionItemDetailsCache cache = new AuctionItemDetailsCache(
            redisTemplate, itemRepository, new ObjectMapper());

    @Test
    void returnsCachedStableItemFieldsWithoutLoadingTheItemFromPostgres() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.multiGet(anyCollection()))
                .thenReturn(List.of("{\"name\":\"Camera\",\"description\":\"Digital camera\",\"imageUrl\":\"https://cdn.example.com/camera.jpg\"}"));

        AuctionItemDetails details = cache.getForItemIds(List.of(10L)).get(10L);

        assertEquals("Camera", details.name());
        assertEquals("Digital camera", details.description());
        assertEquals("https://cdn.example.com/camera.jpg", details.imageUrl());
        verify(itemRepository, never()).findAllById(anyCollection());
    }

    @Test
    void loadsAndCachesStableItemFieldsFromPostgresOnCacheMiss() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.multiGet(anyCollection())).thenReturn(java.util.Collections.singletonList(null));
        when(itemRepository.findAllById(anyCollection())).thenReturn(List.of(Item.builder()
                .id(10L)
                .name("Camera")
                .description("Digital camera")
                .imageUrl("https://cdn.example.com/camera.jpg")
                .build()));

        AuctionItemDetails details = cache.getForItemIds(List.of(10L)).get(10L);

        assertEquals("Camera", details.name());
        assertEquals("Digital camera", details.description());
        assertEquals("https://cdn.example.com/camera.jpg", details.imageUrl());
        verify(valueOperations).set(
                eq("catalog:item-details:10"),
                anyString(),
                eq(Duration.ofMinutes(10)));
    }

    @Test
    void fallsBackToPostgresWhenRedisIsUnavailable() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.multiGet(anyCollection()))
                .thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        when(itemRepository.findAllById(anyCollection())).thenReturn(List.of(Item.builder()
                .id(10L)
                .name("Camera")
                .description("Digital camera")
                .imageUrl("https://cdn.example.com/camera.jpg")
                .build()));

        AuctionItemDetails details = cache.getForItemIds(List.of(10L)).get(10L);

        assertEquals("Camera", details.name());
        assertEquals("Digital camera", details.description());
        assertEquals("https://cdn.example.com/camera.jpg", details.imageUrl());
        verify(valueOperations, never()).set(anyString(), anyString(), eq(Duration.ofMinutes(10)));
    }
}
