package com.bidmesh.auth.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class JwtKeyLoader {
    private JwtKeyLoader() {
    }

    public static RSAPrivateKey loadPrivateKey(String path) {
        try {
            byte[] encoded = decodePem(Path.of(path), "-----BEGIN PRIVATE KEY-----", "-----END PRIVATE KEY-----");
            RSAPrivateKey key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(encoded));
            requireKeySize(key.getModulus().bitLength(), path);
            return key;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Could not load configured JWT private key", e);
        }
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
                byte[] encoded = decodePem(keyFile, "-----BEGIN PUBLIC KEY-----", "-----END PUBLIC KEY-----");
                RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                        .generatePublic(new X509EncodedKeySpec(encoded));
                requireKeySize(key.getModulus().bitLength(), keyFile.toString());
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

    private static byte[] decodePem(Path path, String begin, String end)
            throws IOException {
        String pem = Files.readString(path, StandardCharsets.US_ASCII)
                .replace(begin, "")
                .replace(end, "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(pem);
    }

    private static void requireKeySize(int bits, String path) {
        if (bits < 2048) {
            throw new IllegalStateException("JWT RSA key must be at least 2048 bits: " + path);
        }
    }
}
