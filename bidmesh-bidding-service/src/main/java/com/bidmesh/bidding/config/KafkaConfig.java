package com.bidmesh.bidding.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.time.Duration;
import java.util.Map;

@Configuration
public class KafkaConfig {

    public static final String AUCTION_BIDS_TOPIC = "auction-bids";

    @Bean
    public NewTopic auctionBidsTopic() {
        return TopicBuilder.name(AUCTION_BIDS_TOPIC)
                .partitions(3)
                .replicas(1)
                .configs(Map.of("retention.ms", Long.toString(Duration.ofDays(7).toMillis())))
                .build();
    }

    @Bean
    public NewTopic auctionBidsDeadLetterTopic() {
        return TopicBuilder.name(AUCTION_BIDS_TOPIC + ".DLT")
                .partitions(3)
                .replicas(1)
                .configs(Map.of("retention.ms", Long.toString(Duration.ofDays(30).toMillis())))
                .build();
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> bidNotificationKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory,
            KafkaTemplate<Object, Object> kafkaTemplate) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate);
        recoverer.setFailIfSendResultIsError(true);
        factory.setCommonErrorHandler(new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(1000L, 3L)));
        return factory;
    }
}
