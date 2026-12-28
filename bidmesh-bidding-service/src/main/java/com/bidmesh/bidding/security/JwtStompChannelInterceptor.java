package com.bidmesh.bidding.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class JwtStompChannelInterceptor implements ChannelInterceptor {
    private final JwtUtil jwtUtil;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
        if (!StompCommand.CONNECT.equals(accessor.getCommand())) {
            return message;
        }

        String authorization = accessor.getFirstNativeHeader("Authorization");
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new AccessDeniedException("A valid bearer token is required");
        }

        try {
            Claims claims = jwtUtil.parseToken(authorization.substring(7));
            Long userId = claims.get("userId", Long.class);
            String email = claims.getSubject();
            String username = claims.get("displayName", String.class);
            String role = claims.get("role", String.class);
            if (userId == null || email == null || email.isBlank()
                    || username == null || username.isBlank() || role == null || role.isBlank()) {
                throw new AccessDeniedException("The bearer token is missing required identity claims");
            }

            String authority = role.startsWith("ROLE_") ? role : "ROLE_" + role;
            if (!authority.equals("ROLE_USER") && !authority.equals("ROLE_ADMIN")) {
                throw new AccessDeniedException("The bearer token has an unsupported role");
            }
            accessor.setUser(new BidderPrincipal(userId, email, username));
        } catch (JwtException | IllegalArgumentException e) {
            throw new AccessDeniedException("The bearer token is invalid or expired", e);
        }

        return MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders());
    }
}
