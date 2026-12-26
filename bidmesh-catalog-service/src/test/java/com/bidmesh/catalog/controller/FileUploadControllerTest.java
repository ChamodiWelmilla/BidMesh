package com.bidmesh.catalog.controller;

import com.bidmesh.catalog.model.Item;
import com.bidmesh.catalog.repository.AuctionRepository;
import com.bidmesh.catalog.repository.ItemRepository;
import com.bidmesh.catalog.service.S3Service;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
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
    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    @SuppressWarnings("unchecked")
    private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
    private final S3Service s3Service = mock(S3Service.class);

    private final FileUploadController controller = new FileUploadController(
            itemRepository, auctionRepository, redisTemplate, s3Service);

    @Test
    void uploadImageEvictsOnlyAuctionKeysLinkedToItemWithoutScanningRedis() throws Exception {
        Item item = Item.builder().id(10L).name("Camera").build();
        when(s3Service.isEnabled()).thenReturn(true);
        when(itemRepository.findById(10L)).thenReturn(Optional.of(item));
        when(s3Service.uploadImage(anyString(), anyString(), any(), anyLong()))
                .thenReturn("https://cdn.example.com/camera.jpg");
        when(auctionRepository.findIdByItemIdAndDeletedFalse(10L)).thenReturn(Optional.of(42L));

        MockMultipartFile file = new MockMultipartFile(
                "file", "camera.jpg", "image/jpeg", new byte[]{1, 2, 3});

        ResponseEntity<?> response = controller.uploadImage(10L, file);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(redisTemplate, never()).keys(anyString());
        verify(redisTemplate).delete("auction:42");
    }

    @Test
    void uploadImageSkipsRedisDeleteWhenItemHasNoActiveAuctions() throws Exception {
        Item item = Item.builder().id(11L).name("Watch").build();
        when(s3Service.isEnabled()).thenReturn(true);
        when(itemRepository.findById(11L)).thenReturn(Optional.of(item));
        when(s3Service.uploadImage(anyString(), anyString(), any(), anyLong()))
                .thenReturn("https://cdn.example.com/watch.jpg");
        when(auctionRepository.findIdByItemIdAndDeletedFalse(11L)).thenReturn(Optional.empty());

        MockMultipartFile file = new MockMultipartFile(
                "file", "watch.jpg", "image/jpeg", new byte[]{1, 2, 3});

        ResponseEntity<?> response = controller.uploadImage(11L, file);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(redisTemplate, never()).keys(anyString());
        verify(redisTemplate, never()).delete(anyString());
    }
}
