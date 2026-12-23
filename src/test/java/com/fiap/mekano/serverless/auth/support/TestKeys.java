package com.fiap.mekano.serverless.auth.support;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/** Chave Ed25519 gerada na hora: nenhuma chave real no repositório. */
public final class TestKeys {

    private TestKeys() {
    }

    public static KeyPair generate() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static String pem(KeyPair keyPair) {
        return """
                -----BEGIN PRIVATE KEY-----
                %s
                -----END PRIVATE KEY-----
                """.formatted(
                Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(keyPair.getPrivate().getEncoded())
        );
    }

    public static String pemBase64(KeyPair keyPair) {
        return Base64.getEncoder().encodeToString(pem(keyPair).getBytes(StandardCharsets.UTF_8));
    }
}
