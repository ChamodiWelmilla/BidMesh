package com.bidmesh.catalog.consumer;

import com.bidmesh.catalog.config.KafkaConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogBidDltReplayConsumerTest {
    @Test
    void parksRecordAfterThreeReplayAttempts() {
        @SuppressWarnings("unchecked")
        KafkaTemplate<Object, Object> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture((SendResult<Object, Object>) null));
        CatalogBidDltReplayConsumer consumer = new CatalogBidDltReplayConsumer(kafkaTemplate);
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>(KafkaConfig.CATALOG_BID_DLT, 1, 42L, "bid-42", "{\"bidId\":42}");
        record.headers().add("bidmesh-replay-attempt", "3".getBytes(StandardCharsets.UTF_8));

        consumer.replay(record);

        org.mockito.ArgumentCaptor<ProducerRecord<Object, Object>> captor =
                org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        assertEquals(KafkaConfig.CATALOG_BID_PARKING_TOPIC, captor.getValue().topic());
        assertEquals(1, captor.getValue().partition());
        assertEquals("3", new String(
                captor.getValue().headers().lastHeader("bidmesh-replay-attempt").value(),
                StandardCharsets.UTF_8));
    }
}
