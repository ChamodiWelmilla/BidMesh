package com.bidmesh.bidding.repository;

import com.bidmesh.bidding.model.Bid;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BidRepository extends JpaRepository<Bid, Long> {
    List<Bid> findByBidderIdOrderByBidTimeDesc(Long bidderId);

    Optional<Bid> findByBidderIdAndIdempotencyKey(Long bidderId, String idempotencyKey);
}
