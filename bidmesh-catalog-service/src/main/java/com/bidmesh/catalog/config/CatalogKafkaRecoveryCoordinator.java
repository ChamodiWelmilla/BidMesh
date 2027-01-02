package com.bidmesh.catalog.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
public class CatalogKafkaRecoveryCoordinator {
    private final DataSource dataSource;
    private final Set<MessageListenerContainer> pausedContainers = ConcurrentHashMap.newKeySet();

    public void pauseUntilDatabaseRecovers(MessageListenerContainer container) {
        container.pause();
        pausedContainers.add(container);
        log.warn("Paused Catalog bid partition while waiting for PostgreSQL recovery");
    }

    @Scheduled(fixedDelay = 5000)
    public void resumeWhenDatabaseRecovers() {
        if (pausedContainers.isEmpty() || !isDatabaseAvailable()) {
            return;
        }

        for (MessageListenerContainer container : pausedContainers) {
            if (pausedContainers.remove(container)) {
                container.resume();
                log.info("Resumed Catalog bid partition after PostgreSQL recovery");
            }
        }
    }

    private boolean isDatabaseAvailable() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(2);
        } catch (SQLException e) {
            log.debug("PostgreSQL is not ready to resume Catalog bid processing", e);
            return false;
        }
    }
}
