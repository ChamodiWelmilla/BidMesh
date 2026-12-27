package com.bidmesh.catalog.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.SigningKeyResolverAdapter;
import io.jsonwebtoken.UnsupportedJwtException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.security.interfaces.RSAPublicKey;
import java.util.Map;

@Component
public class JwtUtil {
    private final Map<String, RSAPublicKey> verificationKeys;

    public JwtUtil(@Value("${security.jwt.public-keys-dir}") String publicKeysDirectory) {
        this.verificationKeys = JwtKeyLoader.loadPublicKeys(publicKeysDirectory);
    }

    public Claims parseToken(String token) {
        return Jwts.parserBuilder()
                .setSigningKeyResolver(new SigningKeyResolverAdapter() {
                    @Override
                    public Key resolveSigningKey(JwsHeader header, Claims claims) {
                        if (!SignatureAlgorithm.RS256.getValue().equals(header.getAlgorithm())) {
                            throw new UnsupportedJwtException("Unsupported JWT signature algorithm");
                        }
                        RSAPublicKey key = verificationKeys.get(header.getKeyId());
                        if (key == null) {
                            throw new UnsupportedJwtException("Unrecognized JWT key ID");
                        }
                        return key;
                    }
                })
                .build()
                .parseClaimsJws(token)
                .getBody();
    }
}
