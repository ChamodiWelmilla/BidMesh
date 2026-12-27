package com.bidmesh.gateway.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

import java.text.ParseException;
import java.util.Map;
import java.util.stream.Collectors;

public final class RotatingJwtDecoder implements ReactiveJwtDecoder {
    private final Map<String, ReactiveJwtDecoder> decoders;

    public RotatingJwtDecoder(String publicKeysDirectory) {
        this.decoders = JwtKeyLoader.loadPublicKeys(publicKeysDirectory).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> NimbusReactiveJwtDecoder.withPublicKey(entry.getValue())
                                .signatureAlgorithm(SignatureAlgorithm.RS256)
                                .build()));
    }

    @Override
    public Mono<Jwt> decode(String token) {
        try {
            SignedJWT signedJwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.RS256.equals(signedJwt.getHeader().getAlgorithm())) {
                return Mono.error(new BadJwtException("Unsupported JWT signature algorithm"));
            }
            String keyId = signedJwt.getHeader().getKeyID();
            ReactiveJwtDecoder decoder = decoders.get(keyId);
            if (decoder == null) {
                return Mono.error(new BadJwtException("Unrecognized JWT key ID"));
            }
            return decoder.decode(token);
        } catch (ParseException e) {
            return Mono.error(new BadJwtException("Malformed JWT", e));
        }
    }
}
