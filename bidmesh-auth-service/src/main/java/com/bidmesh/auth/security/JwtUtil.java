package com.bidmesh.auth.security;

import com.bidmesh.auth.model.UserCredential;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.SigningKeyResolverAdapter;
import io.jsonwebtoken.UnsupportedJwtException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Date;
import java.util.Map;

@Component
public class JwtUtil {
    private final RSAPrivateKey signingKey;
    private final String signingKeyId;
    private final Map<String, RSAPublicKey> verificationKeys;

    public JwtUtil(
            @Value("${security.jwt.private-key-path}") String privateKeyPath,
            @Value("${security.jwt.public-keys-dir}") String publicKeysDirectory,
            @Value("${security.jwt.key-id}") String signingKeyId) {
        this.signingKey = JwtKeyLoader.loadPrivateKey(privateKeyPath);
        this.verificationKeys = JwtKeyLoader.loadPublicKeys(publicKeysDirectory);
        RSAPublicKey activePublicKey = verificationKeys.get(signingKeyId);
        if (activePublicKey == null) {
            throw new IllegalStateException("Active JWT key ID has no matching public key");
        }
        if (!signingKey.getModulus().equals(activePublicKey.getModulus())) {
            throw new IllegalStateException("Configured JWT private and public keys do not match");
        }
        this.signingKeyId = signingKeyId;
    }

    public String generateToken(UserCredential credential) {
        Date now = new Date();
        return Jwts.builder()
                .setHeaderParam("kid", signingKeyId)
                .setSubject(credential.getEmail())
                .claim("userId", credential.getUser().getId())
                .claim("displayName", credential.getUser().getUsername())
                .claim("role", credential.getAuthorities().iterator().next().getAuthority())
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + 1000L * 60 * 60 * 10))
                .signWith(signingKey, SignatureAlgorithm.RS256)
                .compact();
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

    public String extractEmail(String token) {
        return parseToken(token).getSubject();
    }

    public boolean validateToken(String token, UserDetails userDetails) {
        Claims claims = parseToken(token);
        return userDetails.getUsername().equals(claims.getSubject())
                && claims.getExpiration().after(new Date());
    }
}
