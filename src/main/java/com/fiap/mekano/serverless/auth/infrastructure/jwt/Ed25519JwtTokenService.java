package com.fiap.mekano.serverless.auth.infrastructure.jwt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Emite o JWT Ed25519 (SECURITY §1.1) de cliente, equipe e serviço, com a
 * mesma chave e o mesmo emissor (RN-063-1). A chave privada vem do Secrets
 * Manager (RN-062-4) ou, só em ambiente local, da variável JWT_PRIVATE_KEY_B64.
 */
@ApplicationScoped
public class Ed25519JwtTokenService implements TokenService {

    private static final String PEM_BEGIN = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_END = "-----END PRIVATE KEY-----";

    private final ObjectMapper objectMapper;
    private final SecretReader secretReader;
    private final Clock clock;
    private final Optional<String> privateKeySecretId;
    private final Optional<String> privateKeyBase64;
    private final String issuer;
    private final String audience;
    private final long ttlSeconds;
    private final String keyId;

    private volatile PrivateKey cachedPrivateKey;

    @Inject
    public Ed25519JwtTokenService(
            ObjectMapper objectMapper,
            SecretReader secretReader,
            Clock clock,
            @ConfigProperty(name = "mekano.auth.jwt-private-key-secret-id")
            Optional<String> privateKeySecretId,
            @ConfigProperty(name = "mekano.auth.jwt-private-key-base64")
            Optional<String> privateKeyBase64,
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
        this.secretReader = secretReader;
        this.clock = clock;
        this.privateKeySecretId = privateKeySecretId;
        this.privateKeyBase64 = privateKeyBase64;
        this.issuer = issuer;
        this.audience = audience;
        this.ttlSeconds = ttlSeconds;
        this.keyId = keyId;
    }

    @Override
    public String generate(TokenSubject subject) {
        return generate(subject, ttlSeconds);
    }

    @Override
    public String generate(TokenSubject subject, long validitySeconds) {
        try {
            long now = clock.instant().getEpochSecond();

            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "EdDSA");
            header.put("typ", "JWT");
            header.put("kid", keyId);

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", issuer);
            claims.put("aud", audience);
            claims.put("sub", subject.subject());
            if (subject.name() != null) {
                claims.put("name", subject.name());
            }
            claims.put("groups", subject.groups());
            claims.put("iat", now);
            claims.put("nbf", now);
            claims.put("exp", now + validitySeconds);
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
                cachedPrivateKey = loadPrivateKey(encodedKey());
            }
            return cachedPrivateKey;
        }
    }

    private String encodedKey() {
        if (privateKeySecretId.isPresent() && !privateKeySecretId.get().isBlank()) {
            return secretReader.find(privateKeySecretId.get())
                    .orElseThrow(() -> new IllegalStateException(
                            "Chave privada do JWT ausente no Secrets Manager"));
        }

        return privateKeyBase64.orElse("");
    }

    /** Aceita o PEM PKCS8 puro ou o PEM em Base64 (formato de JWT_PRIVATE_KEY_B64). */
    private PrivateKey loadPrivateKey(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            throw new IllegalStateException("Chave privada do JWT não configurada");
        }

        try {
            String pem = encoded.contains(PEM_BEGIN)
                    ? encoded
                    : new String(Base64.getDecoder().decode(encoded.trim()), StandardCharsets.UTF_8);

            String normalized = pem
                    .replace(PEM_BEGIN, "")
                    .replace(PEM_END, "")
                    .replaceAll("\\s", "");

            byte[] der = Base64.getDecoder().decode(normalized);

            return KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(der));

        } catch (Exception exception) {
            throw new IllegalStateException("Chave privada Ed25519 inválida");
        }
    }
}
