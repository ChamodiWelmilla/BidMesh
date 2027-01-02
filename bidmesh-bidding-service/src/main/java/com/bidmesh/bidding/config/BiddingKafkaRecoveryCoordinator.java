package com.bidmesh.bidding.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class BiddingKafkaRecoveryCoordinator {
    private final DataSource dataSource;
    private final RedisConnectionFactory redisConnectionFactory;
    private final Set<MessageListenerContainer> pausedContainers = ConcurrentHashMap.newKeySet();

    public void pauseUntilDependenciesRecover(MessageListenerContainer container) {
        container.pause();
        pausedContainers.add(container);
        log.warn("Paused WebSocket bid partition while waiting for PostgreSQL and Redis recovery");
    }

    @Scheduled(fixedDelay = 5000)
    public void resumeWhenDependenciesRecover() {
        if (pausedContainers.isEmpty() || !areDependenciesAvailable()) {
            return;
        }

        for (MessageListenerContainer container : pausedContainers) {
            if (pausedContainers.remove(container)) {
                container.resume();
                log.info("Resumed WebSocket bid partition after dependency recovery");
            }
        }
    }

    private boolean areDependenciesAvailable() {
        return isDatabaseAvailable() && isRedisAvailable();
    }

    private boolean isDatabaseAvailable() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException e) {
            log.debug("PostgreSQL is not ready to resume WebSocket bid processing", e);
            return false;
        }
    }

    private boolean isRedisAvailable() {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            connection.ping();
            return true;
        } catch (DataAccessException e) {
            log.debug("Redis is not ready to resume WebSocket bid processing", e);
            return false;
        }
    }
}
