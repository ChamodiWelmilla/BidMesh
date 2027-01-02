package com.bidmesh.bidding.consumer;

import com.bidmesh.bidding.config.KafkaConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;

@Service
@RequiredArgsConstructor
@Slf4j
public class BidNotificationDltReplayConsumer {
    private static final String REPLAY_ATTEMPT_HEADER = "bidmesh-replay-attempt";
    private static final int MAX_REPLAY_ATTEMPTS = 3;
    private static final long[] REPLAY_DELAYS_MS = {30_000L, 60_000L, 120_000L};

    private final KafkaTemplate<Object, Object> kafkaTemplate;

    @KafkaListener(
            topics = KafkaConfig.WEBSOCKET_BID_DLT,
            groupId = "bidmesh-websocket-dlt-replay",
            containerFactory = "websocketDltReplayKafkaListenerContainerFactory")
    public void replay(ConsumerRecord<String, String> record) {
        int replayAttempts = replayAttempts(record);
        if (replayAttempts >= MAX_REPLAY_ATTEMPTS) {
            publish(record, KafkaConfig.WEBSOCKET_BID_PARKING_TOPIC, replayAttempts);
            log.error("Parked WebSocket bid DLT record from partition {} offset {} after {} replay attempts",
                    record.partition(), record.offset(), replayAttempts);
            return;
        }

        waitBeforeReplay(REPLAY_DELAYS_MS[replayAttempts]);
        int nextAttempt = replayAttempts + 1;
        publish(record, KafkaConfig.WEBSOCKET_BID_REPLAY_TOPIC, nextAttempt);
        log.info("Queued WebSocket bid replay attempt {} for DLT partition {} offset {}",
                nextAttempt, record.partition(), record.offset());
    }

    private int replayAttempts(ConsumerRecord<String, String> record) {
        Header header = record.headers().lastHeader(REPLAY_ATTEMPT_HEADER);
        if (header == null) {
            return 0;
        }
        int attempts = Integer.parseInt(new String(header.value(), StandardCharsets.UTF_8));
        if (attempts < 0) {
            throw new IllegalArgumentException("Replay attempt count cannot be negative");
        }
        return attempts;
    }

    private void waitBeforeReplay(long delayMs) {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to replay WebSocket bid DLT record", e);
        }
    }

    private void publish(ConsumerRecord<String, String> source, String destination, int replayAttempts) {
        RecordHeaders headers = new RecordHeaders(source.headers().toArray());
        headers.remove(REPLAY_ATTEMPT_HEADER);
        headers.add(REPLAY_ATTEMPT_HEADER, Integer.toString(replayAttempts).getBytes(StandardCharsets.UTF_8));
        ProducerRecord<Object, Object> replayRecord = new ProducerRecord<>(
                destination, source.partition(), source.key(), source.value(), headers);
        try {
            kafkaTemplate.send(replayRecord).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing WebSocket bid replay record", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not publish WebSocket bid replay record", e);
        }
    }
}
