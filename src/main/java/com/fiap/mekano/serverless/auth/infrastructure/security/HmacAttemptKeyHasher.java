package com.fiap.mekano.serverless.auth.infrastructure.security;

import com.fiap.mekano.serverless.auth.domain.port.AttemptKeyHasher;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

/** HMAC-SHA256 com o segredo guardado no Secrets Manager (RN-064-2). */
@ApplicationScoped
public class HmacAttemptKeyHasher implements AttemptKeyHasher {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretReader secretReader;
    private final Optional<String> secretId;

    @Inject
    public HmacAttemptKeyHasher(
            SecretReader secretReader,
            @ConfigProperty(name = "mekano.auth.attempts.hmac-secret-id") Optional<String> secretId
    ) {
        this.secretReader = secretReader;
        this.secretId = secretId.filter(value -> !value.isBlank());
    }

    @Override
    public String hash(String value) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key(), ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("Falha ao calcular o HMAC da chave de tentativas", exception);
        }
    }

    private byte[] key() {
        String id = secretId.orElseThrow(() ->
                new IllegalStateException("LOGIN_HMAC_SECRET_ID não configurado"));

        return secretReader.find(id)
                .filter(value -> !value.isBlank())
                .orElseThrow(() -> new IllegalStateException("Segredo do HMAC ausente"))
                .getBytes(StandardCharsets.UTF_8);
    }
}
