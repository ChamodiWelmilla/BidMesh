package com.bidmesh.catalog.repository;

import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.model.AuctionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface AuctionRepository extends JpaRepository<Auction, Long> {
    List<Auction> findAllByDeletedFalse();

    List<Auction> findAllByDeletedFalseAndStatusAndStartTimeLessThanEqual(AuctionStatus status, LocalDateTime time);

    List<Auction> findAllByDeletedFalseAndStatusAndEndTimeLessThanEqual(AuctionStatus status, LocalDateTime time);
}
