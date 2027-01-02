package com.bidmesh.bidding.cache;

import com.bidmesh.bidding.model.AuctionStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuctionStatusCache {
    private static final String KEY_PREFIX = "bidding:auction-status:";
    private static final Duration CACHE_TTL = Duration.ofDays(30);

    private final StringRedisTemplate redisTemplate;

    public Optional<AuctionStatus> getStatus(Long auctionId) {
        try {
            String value = redisTemplate.opsForValue().get(key(auctionId));
            if (value == null) {
                return Optional.empty();
            }
            return Optional.of(AuctionStatus.valueOf(value));
        } catch (DataAccessException e) {
            log.warn("Redis auction status read failed for auction {}; checking PostgreSQL", auctionId, e);
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            log.warn("Invalid cached auction status for auction {}; checking PostgreSQL", auctionId, e);
            return Optional.empty();
        }
    }

    public void putStatus(Long auctionId, AuctionStatus status) {
        try {
            redisTemplate.opsForValue().set(key(auctionId), status.name(), CACHE_TTL);
        } catch (DataAccessException e) {
            log.warn("Redis auction status write failed for auction {}", auctionId, e);
        }
    }

    private String key(Long auctionId) {
        return KEY_PREFIX + auctionId;
    }
}
