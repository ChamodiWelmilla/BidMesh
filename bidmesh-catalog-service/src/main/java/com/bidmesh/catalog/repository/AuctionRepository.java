package com.bidmesh.catalog.repository;

import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AuctionRepository extends JpaRepository<Auction, Long> {
    List<Auction> findAllByDeletedFalse();

    List<Auction> findAllByDeletedFalseAndStatusAndStartTimeLessThanEqual(AuctionStatus status, LocalDateTime time);

    List<Auction> findAllByDeletedFalseAndStatusAndEndTimeLessThanEqual(AuctionStatus status, LocalDateTime time);

    @Query("SELECT a.id FROM Auction a WHERE a.item.id = :itemId AND a.deleted = false")
    Optional<Long> findIdByItemIdAndDeletedFalse(@Param("itemId") Long itemId);

    boolean existsByItemId(Long itemId);
}
