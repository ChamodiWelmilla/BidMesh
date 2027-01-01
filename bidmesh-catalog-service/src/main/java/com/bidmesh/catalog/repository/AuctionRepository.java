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
    @Query("""
            select a.id as id,
                   i.id as itemId,
                   i.category as itemCategory,
                   a.startPrice as startPrice,
                   a.currentPrice as currentPrice,
                   a.startTime as startTime,
                   a.endTime as endTime,
                   a.status as status,
                   a.creatorId as creatorId,
                   a.creatorUsername as creatorUsername,
                   a.bidCount as bidCount,
                   a.deleted as deleted,
                   a.version as version
            from Auction a join a.item i
            where a.id = :id
            """)
    Optional<AuctionCatalogProjection> findCatalogProjectionById(@Param("id") Long id);

    @Query("""
            select a.id as id,
                   i.id as itemId,
                   i.category as itemCategory,
                   a.startPrice as startPrice,
                   a.currentPrice as currentPrice,
                   a.startTime as startTime,
                   a.endTime as endTime,
                   a.status as status,
                   a.creatorId as creatorId,
                   a.creatorUsername as creatorUsername,
                   a.bidCount as bidCount,
                   a.deleted as deleted,
                   a.version as version
            from Auction a join a.item i
            where a.deleted = false
            """)
    List<AuctionCatalogProjection> findAllCatalogProjectionsByDeletedFalse();

    List<Auction> findAllByDeletedFalseAndStatusAndStartTimeLessThanEqual(AuctionStatus status, LocalDateTime time);

    List<Auction> findAllByDeletedFalseAndStatusAndEndTimeLessThanEqual(AuctionStatus status, LocalDateTime time);

    @Query("SELECT a.id FROM Auction a WHERE a.item.id = :itemId AND a.deleted = false")
    Optional<Long> findIdByItemIdAndDeletedFalse(@Param("itemId") Long itemId);

    boolean existsByItemId(Long itemId);
}
