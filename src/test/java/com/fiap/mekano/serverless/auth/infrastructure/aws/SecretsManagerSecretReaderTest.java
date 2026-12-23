package com.fiap.mekano.serverless.auth.infrastructure.aws;

import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import com.fiap.mekano.serverless.auth.support.MutableClock;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueResponse;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecretsManagerSecretReaderTest {

    private final SecretsManagerClient client = mock(SecretsManagerClient.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T12:00:00Z"));
    private final SecretsManagerSecretReader reader = new SecretsManagerSecretReader(client, clock, 300);

    @Test
    void readsAndCachesUntilTtlExpires() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
                .thenReturn(GetSecretValueResponse.builder().secretString("v1").build())
                .thenReturn(GetSecretValueResponse.builder().secretString("v2").build());

        assertEquals(Optional.of("v1"), reader.find("mekano/x"));
        clock.advance(Duration.ofSeconds(299));
        assertEquals(Optional.of("v1"), reader.find("mekano/x"));
        clock.advance(Duration.ofSeconds(2));
        assertEquals(Optional.of("v2"), reader.find("mekano/x"));

        verify(client, times(2)).getSecretValue(any(GetSecretValueRequest.class));
    }

    @Test
    void missingSecretIsEmpty() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
                .thenThrow(ResourceNotFoundException.builder().message("nf").build());

        assertTrue(reader.find("mekano/none").isEmpty());
    }

    @Test
    void otherFailuresPropagate() {
        when(client.getSecretValue(any(GetSecretValueRequest.class)))
                .thenThrow(new IllegalStateException("access denied"));

        assertThrows(IllegalStateException.class, () -> reader.find("mekano/x"));
    }

    @Test
    void serviceSecretStoreUsesPrefixPlusServiceName() {
        SecretReader inner = mock(SecretReader.class);
        when(inner.find("mekano/dev/auth/servico/execution")).thenReturn(Optional.of("s"));

        var store = new SecretsManagerServiceSecretStore(inner, "mekano/dev/auth/servico/");

        assertEquals(Optional.of("s"), store.findSecret("execution"));
    }

    @Test
    void producersBuildClients() {
        System.setProperty("aws.region", "us-east-1");
        var producer = new AwsClientsProducer();

        assertTrue(producer.dynamoDbClient() != null);
        assertTrue(producer.secretsManagerClient() != null);
        assertEquals(java.time.ZoneOffset.UTC, producer.clock().getZone());
    }
}
