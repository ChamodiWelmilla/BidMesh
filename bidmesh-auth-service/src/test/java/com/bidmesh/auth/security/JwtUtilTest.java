package com.bidmesh.auth.security;

import com.bidmesh.auth.model.Role;
import com.bidmesh.auth.model.User;
import com.bidmesh.auth.model.UserCredential;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtUtilTest {
    private static final String KEY_ID = "test-key";

    @TempDir
    Path keysDirectory;

    @Test
    void signsRs256TokenWithKeyIdAndVerifiesItWithPublicKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();

        Path publicKeysDirectory = Files.createDirectory(keysDirectory.resolve("public"));
        Files.writeString(
                keysDirectory.resolve("private.pem"),
                pem("PRIVATE KEY", keyPair.getPrivate().getEncoded()));
        Files.writeString(
                publicKeysDirectory.resolve(KEY_ID + ".pem"),
                pem("PUBLIC KEY", keyPair.getPublic().getEncoded()));

        JwtUtil jwtUtil = new JwtUtil(
                keysDirectory.resolve("private.pem").toString(),
                publicKeysDirectory.toString(),
                KEY_ID);
        User user = User.builder().id(17L).username("bidder").build();
        UserCredential credential = UserCredential.builder()
                .email("bidder@example.com")
                .role(Role.USER)
                .user(user)
                .build();

        String token = jwtUtil.generateToken(credential);
        Claims claims = jwtUtil.parseToken(token);
        String header = new String(
                Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))),
                java.nio.charset.StandardCharsets.UTF_8);

        assertEquals("bidder@example.com", claims.getSubject());
        assertEquals(17L, ((Number) claims.get("userId")).longValue());
        assertTrue(header.contains("\"alg\":\"RS256\""));
        assertTrue(header.contains("\"kid\":\"" + KEY_ID + "\""));
    }

    private static String pem(String type, byte[] encoded) {
        String body = Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(encoded);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }
}
