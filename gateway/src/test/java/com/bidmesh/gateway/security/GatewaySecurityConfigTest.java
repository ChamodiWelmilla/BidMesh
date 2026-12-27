package com.bidmesh.gateway.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewaySecurityConfigTest {
    private static final String OLD_KEY_ID = "old-key";
    private static final String NEW_KEY_ID = "new-key";

    @TempDir
    Path keysDirectory;

    private KeyPair oldKeyPair;
    private KeyPair newKeyPair;

    @BeforeEach
    void setUp() throws Exception {
        oldKeyPair = generateKeyPair();
        newKeyPair = generateKeyPair();
    }

    @Test
    void acceptsValidRs256Token() throws Exception {
        writePublicKey(OLD_KEY_ID, oldKeyPair, keysDirectory);
        ReactiveJwtDecoder decoder = new RotatingJwtDecoder(keysDirectory.toString());

        assertEquals("bidder@example.com",
                decoder.decode(token(oldKeyPair, OLD_KEY_ID, Instant.now().plusSeconds(600))).block().getSubject());
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        writePublicKey(OLD_KEY_ID, oldKeyPair, keysDirectory);
        ReactiveJwtDecoder decoder = new RotatingJwtDecoder(keysDirectory.toString());
        String expired = token(oldKeyPair, OLD_KEY_ID, Instant.now().minusSeconds(300));

        assertThrows(JwtException.class, () -> decoder.decode(expired).block());
    }

    @Test
    void rejectsTamperedToken() throws Exception {
        writePublicKey(OLD_KEY_ID, oldKeyPair, keysDirectory);
        ReactiveJwtDecoder decoder = new RotatingJwtDecoder(keysDirectory.toString());
        String[] parts = token(oldKeyPair, OLD_KEY_ID, Instant.now().plusSeconds(600)).split("\\.");
        parts[1] = (parts[1].charAt(0) == 'A' ? "B" : "A") + parts[1].substring(1);

        assertThrows(JwtException.class, () -> decoder.decode(String.join(".", parts)).block());
    }

    @Test
    void rejectsForgedTokenSignedByUntrustedPrivateKey() throws Exception {
        writePublicKey(OLD_KEY_ID, oldKeyPair, keysDirectory);
        ReactiveJwtDecoder decoder = new RotatingJwtDecoder(keysDirectory.toString());
        KeyPair attackerKeyPair = generateKeyPair();
        String forged = token(attackerKeyPair, OLD_KEY_ID, Instant.now().plusSeconds(600));

        assertThrows(JwtException.class, () -> decoder.decode(forged).block());
    }

    @Test
    void acceptsOverlappingRotationKeysAndRejectsRemovedCompromisedKey() throws Exception {
        writePublicKey(OLD_KEY_ID, oldKeyPair, keysDirectory);
        writePublicKey(NEW_KEY_ID, newKeyPair, keysDirectory);
        ReactiveJwtDecoder overlappingDecoder = new RotatingJwtDecoder(keysDirectory.toString());
        String oldToken = token(oldKeyPair, OLD_KEY_ID, Instant.now().plusSeconds(600));
        String newToken = token(newKeyPair, NEW_KEY_ID, Instant.now().plusSeconds(600));

        assertEquals("bidder@example.com", overlappingDecoder.decode(oldToken).block().getSubject());
        assertEquals("bidder@example.com", overlappingDecoder.decode(newToken).block().getSubject());

        Files.delete(keysDirectory.resolve(OLD_KEY_ID + ".pem"));
        ReactiveJwtDecoder rotatedDecoder = new RotatingJwtDecoder(keysDirectory.toString());

        assertThrows(JwtException.class, () -> rotatedDecoder.decode(oldToken).block());
        assertEquals("bidder@example.com", rotatedDecoder.decode(newToken).block().getSubject());
    }

    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static void writePublicKey(String keyId, KeyPair keyPair, Path directory) throws Exception {
        String encoded = Base64.getMimeEncoder(64, new byte[] { '\n' })
                .encodeToString(keyPair.getPublic().getEncoded());
        String pem = "-----BEGIN PUBLIC KEY-----\n" + encoded + "\n-----END PUBLIC KEY-----\n";
        Files.writeString(directory.resolve(keyId + ".pem"), pem);
    }

    private static String token(KeyPair keyPair, String keyId, Instant expiresAt) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("bidder@example.com")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build(),
                claims);
        jwt.sign(new RSASSASigner(keyPair.getPrivate()));
        return jwt.serialize();
    }
}
