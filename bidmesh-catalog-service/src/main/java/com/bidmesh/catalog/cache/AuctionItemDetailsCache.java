package com.bidmesh.catalog.cache;

import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.ItemRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuctionItemDetailsCache {
    private static final String KEY_PREFIX = "catalog:item-details:";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;
    private final ItemRepository itemRepository;
    private final ObjectMapper objectMapper;

    public Map<Long, AuctionItemDetails> getForItemIds(Collection<Long> itemIds) {
        List<Long> uniqueItemIds = new ArrayList<>(new LinkedHashSet<>(itemIds));
        if (uniqueItemIds.isEmpty()) {
            return Map.of();
        }

        List<String> keys = uniqueItemIds.stream().map(this::key).toList();
        Map<Long, AuctionItemDetails> detailsByItemId = new HashMap<>();
        List<Long> missingItemIds = new ArrayList<>();
        boolean redisAvailable = true;
        List<String> cachedValues;
        try {
            cachedValues = redisTemplate.opsForValue().multiGet(keys);
        } catch (DataAccessException e) {
            log.warn("Redis cache read failed for catalog item details; loading from PostgreSQL", e);
            cachedValues = null;
            redisAvailable = false;
        }

        for (int i = 0; i < uniqueItemIds.size(); i++) {
            Long itemId = uniqueItemIds.get(i);
            String cachedValue = cachedValues != null && i < cachedValues.size() ? cachedValues.get(i) : null;
            if (!redisAvailable || cachedValue == null) {
                missingItemIds.add(itemId);
                continue;
            }

            try {
                AuctionItemDetails details = objectMapper.readValue(cachedValue, AuctionItemDetails.class);
                if (details == null) {
                    missingItemIds.add(itemId);
                } else {
                    detailsByItemId.put(itemId, details);
                }
            } catch (JsonProcessingException e) {
                log.warn("Invalid cached catalog item details for item {}; loading from PostgreSQL", itemId, e);
                missingItemIds.add(itemId);
            }
        }

        if (!missingItemIds.isEmpty()) {
            Map<Long, Item> itemsById = new HashMap<>();
            for (Item item : itemRepository.findAllById(missingItemIds)) {
                itemsById.put(item.getId(), item);
                detailsByItemId.put(item.getId(), toDetails(item));
            }

            for (Long itemId : missingItemIds) {
                if (!itemsById.containsKey(itemId)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found");
                }
            }

            if (redisAvailable) {
                cacheMissingItems(missingItemIds, detailsByItemId);
            }
        }

        return Map.copyOf(detailsByItemId);
    }

    public void evictItemDetails(Long itemId) {
        try {
            redisTemplate.delete(key(itemId));
        } catch (DataAccessException e) {
            log.warn("Redis cache eviction failed for catalog item {}", itemId, e);
        }
    }

    private void cacheMissingItems(List<Long> itemIds, Map<Long, AuctionItemDetails> detailsByItemId) {
        ValueOperations<String, String> valueOperations = redisTemplate.opsForValue();
        for (Long itemId : itemIds) {
            try {
                String value = objectMapper.writeValueAsString(detailsByItemId.get(itemId));
                valueOperations.set(key(itemId), value, CACHE_TTL);
            } catch (DataAccessException e) {
                log.warn("Redis cache write failed for catalog item {}", itemId, e);
                return;
            } catch (JsonProcessingException e) {
                log.warn("Could not serialize catalog item details for item {}", itemId, e);
            }
        }
    }

    private AuctionItemDetails toDetails(Item item) {
        return new AuctionItemDetails(item.getName(), item.getDescription(), item.getImageUrl());
    }

    private String key(Long itemId) {
        return KEY_PREFIX + itemId;
    }
}
