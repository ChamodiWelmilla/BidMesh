package com.bidmesh.bidding.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.BackOffHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.messaging.MessagingException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.FixedBackOff;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeoutException;

@Configuration
public class KafkaConfig {

    public static final String AUCTION_BIDS_TOPIC = "auction-bids";
    public static final String WEBSOCKET_BID_DLT = AUCTION_BIDS_TOPIC + ".websocket.DLT";
    public static final String WEBSOCKET_BID_REPLAY_TOPIC = AUCTION_BIDS_TOPIC + ".websocket.replay";
    public static final String WEBSOCKET_BID_PARKING_TOPIC = AUCTION_BIDS_TOPIC + ".websocket.parking";

    @Bean
    public NewTopic auctionBidsTopic() {
        return TopicBuilder.name(AUCTION_BIDS_TOPIC)
                .partitions(3)
                .replicas(3)
                .configs(Map.of(
                        "retention.ms", Long.toString(Duration.ofDays(7).toMillis()),
                        "min.insync.replicas", "2"))
                .build();
    }

    @Bean
    public NewTopic websocketBidDeadLetterTopic() {
        return TopicBuilder.name(WEBSOCKET_BID_DLT)
                .partitions(3)
                .replicas(3)
                .configs(Map.of(
                        "retention.ms", Long.toString(Duration.ofDays(30).toMillis()),
                        "min.insync.replicas", "2"))
                .build();
    }

    @Bean
    public NewTopic websocketBidReplayTopic() {
        return TopicBuilder.name(WEBSOCKET_BID_REPLAY_TOPIC)
                .partitions(3)
                .replicas(3)
                .configs(Map.of(
                        "retention.ms", Long.toString(Duration.ofDays(30).toMillis()),
                        "min.insync.replicas", "2"))
                .build();
    }

    @Bean
    public NewTopic websocketBidParkingTopic() {
        return TopicBuilder.name(WEBSOCKET_BID_PARKING_TOPIC)
                .partitions(3)
                .replicas(3)
                .configs(Map.of(
                        "retention.ms", Long.toString(Duration.ofDays(30).toMillis()),
                        "min.insync.replicas", "2"))
                .build();
    }

    @Bean
    public ThreadPoolTaskScheduler biddingKafkaBackOffTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("bidding-kafka-backoff-");
        return scheduler;
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> bidNotificationKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory,
            KafkaTemplate<Object, Object> kafkaTemplate,
            ThreadPoolTaskScheduler biddingKafkaBackOffTaskScheduler,
            BiddingKafkaRecoveryCoordinator recoveryCoordinator) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        factory.setConcurrency(3);
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(WEBSOCKET_BID_DLT, record.partition()));
        recoverer.setFailIfSendResultIsError(true);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(
                recoverer,
                new FixedBackOff(1000L, 3L),
                recoveryBackOffHandler(biddingKafkaBackOffTaskScheduler, recoveryCoordinator));
        errorHandler.setSeekAfterError(true);
        errorHandler.addNotRetryableExceptions(
                DeserializationException.class,
                SerializationException.class,
                JsonProcessingException.class,
                IllegalArgumentException.class);
        errorHandler.setBackOffFunction((record, exception) ->
                isTransientFailure(exception) ? transientBackOff() : new FixedBackOff(1000L, 3L));
        factory.setCommonErrorHandler(errorHandler);
        return factory;
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> websocketDltReplayKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory,
            KafkaTemplate<Object, Object> kafkaTemplate) {
        Map<String, Object> consumerProperties = new HashMap<>(consumerFactory.getConfigurationProperties());
        consumerProperties.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 1);
        consumerProperties.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, 900_000);
        ConsumerFactory<Object, Object> replayConsumerFactory = new DefaultKafkaConsumerFactory<>(consumerProperties);

        ConcurrentKafkaListenerContainerFactory<Object, Object> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, consumerFactory);
        factory.setConsumerFactory(replayConsumerFactory);
        factory.setConcurrency(3);

        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(WEBSOCKET_BID_PARKING_TOPIC, record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        factory.setCommonErrorHandler(new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 3L)));
        return factory;
    }

    private BackOff transientBackOff() {
        return () -> new BackOffExecution() {
            private int retryCount;

            @Override
            public long nextBackOff() {
                return switch (retryCount++) {
                    case 0 -> 1000L;
                    case 1 -> 2000L;
                    case 2 -> 4000L;
                    default -> 5000L;
                };
            }
        };
    }

    private BackOffHandler recoveryBackOffHandler(
            ThreadPoolTaskScheduler taskScheduler,
            BiddingKafkaRecoveryCoordinator recoveryCoordinator) {
        return new BackOffHandler() {
            @Override
            public void onNextBackOff(
                    @Nullable MessageListenerContainer container,
                    @NonNull Exception exception,
                    long nextBackOff) {
                if (nextBackOff == BackOffExecution.STOP) {
                    return;
                }
                if (container == null) {
                    throw new IllegalStateException("Listener container is required for Kafka backoff handling");
                }
                if (isTransientFailure(exception) && nextBackOff > 4000L) {
                    recoveryCoordinator.pauseUntilDependenciesRecover(container);
                    return;
                }
                container.pause();
                taskScheduler.schedule(
                        container::resume,
                        Objects.requireNonNull(Instant.now().plusMillis(nextBackOff)));
            }
        };
    }

    private boolean isTransientFailure(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof TransientDataAccessException
                    || current instanceof DataAccessResourceFailureException
                    || current instanceof CannotGetJdbcConnectionException
                    || current instanceof RedisConnectionFailureException
                    || current instanceof SQLTransientException
                    || current instanceof SQLRecoverableException
                    || current instanceof ConnectException
                    || current instanceof SocketException
                    || current instanceof SocketTimeoutException
                    || current instanceof UnknownHostException
                    || current instanceof TimeoutException
                    || current instanceof MessagingException
                    || current instanceof SQLException sqlException && isTransientSqlState(sqlException)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isTransientSqlState(SQLException exception) {
        String sqlState = exception.getSQLState();
        return sqlState != null && (sqlState.startsWith("08") || sqlState.startsWith("40"));
    }
}
