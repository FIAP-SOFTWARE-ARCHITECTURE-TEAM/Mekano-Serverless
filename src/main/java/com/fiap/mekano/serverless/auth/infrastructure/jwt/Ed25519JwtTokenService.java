
package com.fiap.mekano.serverless.auth.infrastructure.jwt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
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

    private final ObjectMapper objectMapper;
    private final String privateKeyBase64;
    private final String issuer;
    private final String audience;
    private final long ttlSeconds;
    private final String keyId;

    private volatile PrivateKey cachedPrivateKey;

    @Inject
    public Ed25519JwtTokenService(
            ObjectMapper objectMapper,
            @ConfigProperty(name = "mekano.auth.jwt-private-key-base64")
            String privateKeyBase64,
            @ConfigProperty(name = "mekano.auth.jwt.issuer")
            String issuer,
            @ConfigProperty(name = "mekano.auth.jwt.audience")
            String audience,
            @ConfigProperty(name = "mekano.auth.jwt.ttl-seconds")
            long ttlSeconds,
            @ConfigProperty(name = "mekano.auth.jwt.key-id")
            String keyId
    ) {
        this.objectMapper = objectMapper;
        this.privateKeyBase64 = privateKeyBase64;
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
                cachedPrivateKey = loadPrivateKey(privateKeyBase64);
            }
            return cachedPrivateKey;
        }
    }

    private PrivateKey loadPrivateKey(String encodedPem) {
        if (encodedPem == null || encodedPem.isBlank()) {
            throw new IllegalStateException("JWT_PRIVATE_KEY_B64 não configurada");
        }

        try {
            String pem = new String(
                    Base64.getDecoder().decode(encodedPem),
                    StandardCharsets.UTF_8
            );

            String normalized = pem
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");

            byte[] der = Base64.getDecoder().decode(normalized);

            return KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Chave privada Ed25519 inválida",
                    exception
            );
        }
    }
}
