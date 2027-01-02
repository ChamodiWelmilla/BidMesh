package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.config.KafkaConfig;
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

class BidNotificationDltReplayConsumerTest {
    @Test
    void parksRecordAfterThreeReplayAttempts() {
        @SuppressWarnings("unchecked")
        KafkaTemplate<Object, Object> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture((SendResult<Object, Object>) null));
        BidNotificationDltReplayConsumer consumer = new BidNotificationDltReplayConsumer(kafkaTemplate);
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>(KafkaConfig.WEBSOCKET_BID_DLT, 1, 42L, "bid-42", "{\"bidId\":42}");
        record.headers().add("bidmesh-replay-attempt", "3".getBytes(StandardCharsets.UTF_8));

        consumer.replay(record);

        org.mockito.ArgumentCaptor<ProducerRecord<Object, Object>> captor =
                org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        assertEquals(KafkaConfig.WEBSOCKET_BID_PARKING_TOPIC, captor.getValue().topic());
        assertEquals(1, captor.getValue().partition());
        assertEquals("3", new String(
                captor.getValue().headers().lastHeader("bidmesh-replay-attempt").value(),
                StandardCharsets.UTF_8));
    }
}
