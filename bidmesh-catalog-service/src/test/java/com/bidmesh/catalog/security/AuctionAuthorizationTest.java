package com.bidmesh.catalog.security;

import com.bidmesh.catalog.model.Auction;
import com.bidmesh.catalog.repository.AuctionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuctionAuthorizationTest {
    private final AuctionRepository auctionRepository = mock(AuctionRepository.class);
    private final AuctionAuthorization auctionAuthorization = new AuctionAuthorization(auctionRepository);

    @Test
    void allowsAuctionCreator() {
        Auction auction = Auction.builder().creatorId(7L).deleted(false).build();
        when(auctionRepository.findById(4L)).thenReturn(Optional.of(auction));

        assertTrue(auctionAuthorization.isCreator(4L, authentication(new CatalogPrincipal(
                7L, "creator@example.com", "Creator"))));
    }

    @Test
    void deniesDifferentUserAndDeletedAuction() {
        Auction auction = Auction.builder().creatorId(7L).deleted(false).build();
        when(auctionRepository.findById(4L)).thenReturn(Optional.of(auction));
        when(auctionRepository.findById(5L))
                .thenReturn(Optional.of(Auction.builder().creatorId(7L).deleted(true).build()));

        Authentication differentUser = authentication(new CatalogPrincipal(
                8L, "other@example.com", "Other"));

        assertFalse(auctionAuthorization.isCreator(4L, differentUser));
        assertFalse(auctionAuthorization.isCreator(5L, authentication(new CatalogPrincipal(
                7L, "creator@example.com", "Creator"))));
        assertFalse(auctionAuthorization.isCreator(6L, differentUser));
    }

    private Authentication authentication(CatalogPrincipal principal) {
        Authentication authentication = mock(Authentication.class);
        when(authentication.getPrincipal()).thenReturn(principal);
        return authentication;
    }
}
