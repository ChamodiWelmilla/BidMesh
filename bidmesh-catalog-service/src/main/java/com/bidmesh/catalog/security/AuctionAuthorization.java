package com.bidmesh.catalog.security;

import com.bidmesh.catalog.repository.AuctionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@RequiredArgsConstructor
public class AuctionAuthorization {
    private final AuctionRepository auctionRepository;

    public boolean isCreator(Long auctionId, Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof CatalogPrincipal principal)) {
            return false;
        }

        return auctionRepository.findById(auctionId)
                .filter(auction -> !auction.isDeleted())
                .map(auction -> Objects.equals(auction.getCreatorId(), principal.userId()))
                .orElse(false);
    }
}
