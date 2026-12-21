package com.fiap.mekano.serverless.auth.infrastructure.aws;

import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lê segredos do Secrets Manager com cache curto em memória (instância
 * quente da Lambda). O valor nunca vai para log.
 */
@ApplicationScoped
public class SecretsManagerSecretReader implements SecretReader {

    private record Cached(Optional<String> value, Instant expiresAt) {
    }

    private final SecretsManagerClient client;
    private final Clock clock;
    private final Duration ttl;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Inject
    public SecretsManagerSecretReader(
            SecretsManagerClient client,
            Clock clock,
            @ConfigProperty(name = "mekano.auth.secrets-cache-seconds") long cacheSeconds
    ) {
        this.client = client;
        this.clock = clock;
        this.ttl = Duration.ofSeconds(cacheSeconds);
    }

    @Override
    public Optional<String> find(String secretId) {
        Instant now = clock.instant();
        Cached cached = cache.get(secretId);

        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.value();
        }

        Optional<String> value;
        try {
            value = Optional.ofNullable(client.getSecretValue(
                    GetSecretValueRequest.builder().secretId(secretId).build()
            ).secretString());
        } catch (ResourceNotFoundException exception) {
            value = Optional.empty();
        }

        cache.put(secretId, new Cached(value, now.plus(ttl)));
        return value;
    }
}
