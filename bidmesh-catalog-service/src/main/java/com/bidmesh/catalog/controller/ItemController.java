package com.bidmesh.catalog.controller;

import com.bidmesh.catalog.cache.AuctionItemDetailsCache;
import com.bidmesh.catalog.repository.ItemRepository;
import com.bidmesh.catalog.model.Item;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/items")
@RequiredArgsConstructor
@CrossOrigin(origins = "http://localhost:3000")
public class ItemController {

    private final ItemRepository itemRepository;
    private final AuctionItemDetailsCache itemDetailsCache;

    @PostMapping
    public ResponseEntity<Item> createItem(@RequestBody Item item) {
        Item savedItem = itemRepository.save(item);
        itemDetailsCache.evictItemDetails(savedItem.getId());
        return ResponseEntity.ok(savedItem);
    }
}
