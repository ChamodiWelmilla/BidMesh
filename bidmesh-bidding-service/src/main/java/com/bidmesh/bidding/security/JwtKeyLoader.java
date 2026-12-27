package com.bidmesh.bidding.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class JwtKeyLoader {
    private JwtKeyLoader() {
    }

    public static Map<String, RSAPublicKey> loadPublicKeys(String directory) {
        Path keyDirectory = Path.of(directory);
        try (Stream<Path> paths = Files.list(keyDirectory)) {
            List<Path> keyFiles = paths
                    .filter(path -> path.getFileName().toString().endsWith(".pem"))
                    .sorted()
                    .toList();
            Map<String, RSAPublicKey> keys = new HashMap<>();
            for (Path keyFile : keyFiles) {
                String filename = keyFile.getFileName().toString();
                String keyId = filename.substring(0, filename.length() - 4);
                byte[] encoded = decodePem(keyFile);
                RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                        .generatePublic(new X509EncodedKeySpec(encoded));
                if (key.getModulus().bitLength() < 2048) {
                    throw new IllegalStateException("JWT RSA public key must be at least 2048 bits");
                }
                if (keys.putIfAbsent(keyId, key) != null) {
                    throw new IllegalStateException("Duplicate JWT key ID: " + keyId);
                }
            }
            if (keys.isEmpty()) {
                throw new IllegalStateException("No JWT public keys found in configured directory");
            }
            return Map.copyOf(keys);
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Could not load configured JWT public keys", e);
        }
    }

    private static byte[] decodePem(Path path) throws IOException {
        String pem = Files.readString(path, StandardCharsets.US_ASCII)
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(pem);
    }
}
