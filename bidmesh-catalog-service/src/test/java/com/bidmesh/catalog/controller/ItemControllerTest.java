package com.bidmesh.catalog.controller;

import com.bidmesh.catalog.cache.AuctionItemDetailsCache;
import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.ItemRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemControllerTest {
    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final AuctionItemDetailsCache itemDetailsCache = mock(AuctionItemDetailsCache.class);
    private final ItemController controller = new ItemController(itemRepository, itemDetailsCache);

    @Test
    void savesItemAndEvictsItsCachedDetails() {
        Item item = Item.builder().id(10L).name("Camera").build();
        when(itemRepository.save(item)).thenReturn(item);

        ResponseEntity<Item> response = controller.createItem(item);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(item, response.getBody());
        verify(itemDetailsCache).evictItemDetails(10L);
    }
}
