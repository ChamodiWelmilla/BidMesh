package com.bidmesh.bidding.security;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtStompChannelInterceptorTest {
    private final JwtUtil jwtUtil = mock(JwtUtil.class);
    private final JwtStompChannelInterceptor interceptor = new JwtStompChannelInterceptor(jwtUtil);
    private final MessageChannel channel = mock(MessageChannel.class);

    @Test
    void authenticatesConnectWithValidatedJwtClaims() {
        Claims claims = mock(Claims.class);
        when(jwtUtil.parseToken("valid-token")).thenReturn(claims);
        when(claims.get("userId", Long.class)).thenReturn(42L);
        when(claims.getSubject()).thenReturn("bidder@example.com");
        when(claims.get("displayName", String.class)).thenReturn("Bidder");
        when(claims.get("role", String.class)).thenReturn("ROLE_USER");

        Message<?> result = interceptor.preSend(connectMessage("Bearer valid-token"), channel);
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(result);

        assertTrue(accessor.getUser() instanceof BidderPrincipal);
        BidderPrincipal principal = (BidderPrincipal) accessor.getUser();
        assertEquals(42L, principal.userId());
        assertEquals("bidder@example.com", principal.getName());
        assertEquals("Bidder", principal.username());
    }

    @Test
    void rejectsConnectWithoutBearerToken() {
        assertThrows(AccessDeniedException.class,
                () -> interceptor.preSend(connectMessage(null), channel));
    }

    private Message<byte[]> connectMessage(String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (authorization != null) {
            accessor.addNativeHeader("Authorization", authorization);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
