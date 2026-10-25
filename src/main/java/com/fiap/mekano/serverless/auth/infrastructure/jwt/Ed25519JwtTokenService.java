package com.fiap.mekano.serverless.auth.infrastructure.jwt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.port.SecretProvider;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@ApplicationScoped
public class Ed25519JwtTokenService implements TokenService {

    private final SecretProvider secretProvider;
    private final ObjectMapper objectMapper;
    private final String privateKeySecretArn;
    private final String issuer;
    private final String audience;
    private final long ttlSeconds;
    private final String keyId;

    private volatile PrivateKey cachedPrivateKey;

    @Inject
    public Ed25519JwtTokenService(
            SecretProvider secretProvider,
            ObjectMapper objectMapper,
            @ConfigProperty(name = "mekano.auth.jwt-private-key-secret-arn")
            String privateKeySecretArn,
            @ConfigProperty(name = "mekano.auth.jwt.issuer")
            String issuer,
            @ConfigProperty(name = "mekano.auth.jwt.audience")
            String audience,
            @ConfigProperty(name = "mekano.auth.jwt.ttl-seconds")
            long ttlSeconds,
            @ConfigProperty(name = "mekano.auth.jwt.key-id")
            String keyId
    ) {
        this.secretProvider = secretProvider;
        this.objectMapper = objectMapper;
        this.privateKeySecretArn = privateKeySecretArn;
        this.issuer = issuer;
        this.audience = audience;
        this.ttlSeconds = ttlSeconds;
        this.keyId = keyId;
    }

    @Override
    public String generate(Customer customer) {
        try {
            long now = Instant.now().getEpochSecond();

            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "EdDSA");
            header.put("typ", "JWT");
            header.put("kid", keyId);

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", issuer);
            claims.put("aud", audience);
            claims.put("sub", customer.id().toString());
            claims.put("name", customer.name());
            claims.put("groups", customer.roles());
            claims.put("iat", now);
            claims.put("nbf", now);
            claims.put("exp", now + ttlSeconds);
            claims.put("jti", UUID.randomUUID().toString());

            String encodedHeader = base64Url(json(header));
            String encodedPayload = base64Url(json(claims));
            String signingInput = encodedHeader + "." + encodedPayload;

            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));

            String signature = Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(signer.sign());

            return signingInput + "." + signature;

        } catch (Exception exception) {
            throw new IllegalStateException("Falha ao gerar JWT", exception);
        }
    }

    @Override
    public long expiresInSeconds() {
        return ttlSeconds;
    }

    private byte[] json(Object value) throws JsonProcessingException {
        return objectMapper.writeValueAsBytes(value);
    }

    private String base64Url(byte[] content) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(content);
    }

    private PrivateKey privateKey() {
        PrivateKey current = cachedPrivateKey;

        if (current != null) {
            return current;
        }

        synchronized (this) {
            if (cachedPrivateKey == null) {
                cachedPrivateKey = loadPrivateKey(
                        secretProvider.getSecret(privateKeySecretArn)
                );
            }
            return cachedPrivateKey;
        }
    }

    private PrivateKey loadPrivateKey(String secretValue) {
        try {
            String pem = extractPem(secretValue)
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");

            byte[] der = Base64.getDecoder().decode(pem);

            return KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Chave privada Ed25519 inválida",
                    exception
            );
        }
    }

    private String extractPem(String secretValue) {
        String trimmed = secretValue == null ? "" : secretValue.trim();

        if (trimmed.startsWith("{")) {
            try {
                Map<?, ?> json = objectMapper.readValue(trimmed, Map.class);
                Object privateKey = json.get("private_key");

                if (privateKey != null) {
                    return privateKey.toString();
                }
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException(
                        "JSON do secret JWT inválido",
                        exception
                );
            }
        }

        return trimmed;
    }
}
