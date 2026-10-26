package com.fiap.mekano.serverless.auth.infrastructure.secrets;

import com.fiap.mekano.serverless.auth.domain.port.SecretProvider;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class AwsSecretsManagerSecretProvider implements SecretProvider {

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    private final SecretsManagerClient client = SecretsManagerClient.builder()
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build();

    @Override
    public String getSecret(String secretId) {
        if (secretId == null || secretId.isBlank()) {
            throw new IllegalStateException("Secret id não configurado");
        }

        return cache.computeIfAbsent(secretId, this::loadSecret);
    }

    private String loadSecret(String secretId) {
        return client.getSecretValue(
                GetSecretValueRequest.builder()
                        .secretId(secretId)
                        .build()
        ).secretString();
    }

    @PreDestroy
    void close() {
        client.close();
    }
}
