package com.bidmesh.catalog.repository;

import com.bidmesh.catalog.model.AuctionStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public interface AuctionCatalogProjection {
    Long getId();

    Long getItemId();

    String getItemCategory();

    BigDecimal getStartPrice();

    BigDecimal getCurrentPrice();

    LocalDateTime getStartTime();

    LocalDateTime getEndTime();

    AuctionStatus getStatus();

    Long getCreatorId();

    String getCreatorUsername();

    long getBidCount();

    boolean isDeleted();

    Long getVersion();
}
