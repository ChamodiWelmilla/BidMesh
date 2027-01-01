package com.bidmesh.catalog.controller;

import com.bidmesh.catalog.cache.AuctionItemDetailsCache;
import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.ItemRepository;
import com.bidmesh.catalog.service.S3Service;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileUploadControllerTest {

    private final ItemRepository itemRepository = mock(ItemRepository.class);
    private final AuctionItemDetailsCache itemDetailsCache = mock(AuctionItemDetailsCache.class);
    private final S3Service s3Service = mock(S3Service.class);

    private final FileUploadController controller = new FileUploadController(
            itemRepository, itemDetailsCache, s3Service);

    @Test
    void uploadImageSavesItemAndEvictsCachedDetails() throws Exception {
        Item item = Item.builder().id(10L).name("Camera").build();
        when(s3Service.isEnabled()).thenReturn(true);
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));
        when(s3Service.uploadImage(anyString(), anyString(), any(), anyLong()))
                .thenReturn("https://cdn.example.com/camera.jpg");

        MockMultipartFile file = new MockMultipartFile(
                "file", "camera.jpg", "image/jpeg", new byte[]{1, 2, 3});

        ResponseEntity<?> response = controller.uploadImage(10L, file);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(itemRepository).save(item);
        verify(itemDetailsCache).evictItemDetails(10L);
    }

    @Test
    void uploadImageReturnsNotFoundWhenItemDoesNotExist() throws Exception {
        when(s3Service.isEnabled()).thenReturn(true);
        when(itemRepository.findById(11L)).thenReturn(Optional.empty());

        MockMultipartFile file = new MockMultipartFile(
                "file", "watch.jpg", "image/jpeg", new byte[]{1, 2, 3});

        ResponseEntity<?> response = controller.uploadImage(11L, file);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(itemRepository, never()).save(any());
        verify(itemDetailsCache, never()).evictItemDetails(anyLong());
    }
}
