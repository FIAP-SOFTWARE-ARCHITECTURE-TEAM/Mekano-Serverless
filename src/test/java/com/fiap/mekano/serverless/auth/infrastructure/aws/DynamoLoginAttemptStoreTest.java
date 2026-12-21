package com.fiap.mekano.serverless.auth.infrastructure.aws;

import com.fiap.mekano.serverless.auth.domain.FailureResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DynamoLoginAttemptStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    private static final Duration FIFTEEN = Duration.ofMinutes(15);

    private DynamoDbClient client;
    private DynamoLoginAttemptStore store;

    @BeforeEach
    void setUp() {
        client = mock(DynamoDbClient.class);
        store = new DynamoLoginAttemptStore(client, "login_tentativas");
    }

    private static ConditionalCheckFailedException conditionFailed() {
        return ConditionalCheckFailedException.builder().message("cond").build();
    }

    private static UpdateItemResponse attempts(int value) {
        return UpdateItemResponse.builder()
                .attributes(Map.of("TENTATIVAS", AttributeValue.builder().n(Integer.toString(value)).build()))
                .build();
    }

    @Test
    void blockedUntilReadsConsistentlyAndComparesWithNow() {
        when(client.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder()
                .item(Map.of("BLOQUEADO_ATE",
                        AttributeValue.builder().s("2026-12-20T12:10:00.000Z").build()))
                .build());

        assertEquals(Optional.of(Instant.parse("2026-12-20T12:10:00Z")), store.blockedUntil("CPF#h", NOW));
        assertTrue(store.blockedUntil("CPF#h", NOW.plus(Duration.ofMinutes(10))).isEmpty());

        ArgumentCaptor<GetItemRequest> request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(client, times(2)).getItem(request.capture());
        assertEquals("login_tentativas", request.getValue().tableName());
        assertTrue(request.getValue().consistentRead());
        assertEquals("CPF#h", request.getValue().key().get("CHAVE").s());
    }

    @Test
    void blockedUntilIsEmptyWithoutItemOrBlock() {
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().build())
                .thenReturn(GetItemResponse.builder()
                        .item(Map.of("TENTATIVAS", AttributeValue.builder().n("2").build())).build());

        assertTrue(store.blockedUntil("k", NOW).isEmpty());
        assertTrue(store.blockedUntil("k", NOW).isEmpty());
    }

    @Test
    void incrementsActiveCounterWithoutBlockingBelowLimit() {
        when(client.updateItem(any(UpdateItemRequest.class))).thenReturn(attempts(3));

        FailureResult result = store.registerFailure("CPF#h", NOW, 5, FIFTEEN, FIFTEEN);

        assertEquals(3, result.attempts());
        assertTrue(result.blockedUntil().isEmpty());

        ArgumentCaptor<UpdateItemRequest> request = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client).updateItem(request.capture());
        UpdateItemRequest sent = request.getValue();
        assertTrue(sent.updateExpression().contains("TENTATIVAS + :one"));
        assertTrue(sent.conditionExpression().contains("ATUALIZADO_EM > :stale"));
        assertEquals("TTL", sent.expressionAttributeNames().get("#ttl"));
        assertEquals("2026-12-20T11:45:00.000Z", sent.expressionAttributeValues().get(":stale").s());
        assertEquals(Long.toString(NOW.plus(FIFTEEN).getEpochSecond()),
                sent.expressionAttributeValues().get(":ttl").n());
    }

    @Test
    void restartsCounterWhenItemIsMissingOrStale() {
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenThrow(conditionFailed())
                .thenReturn(UpdateItemResponse.builder().build());

        FailureResult result = store.registerFailure("CPF#h", NOW, 5, FIFTEEN, FIFTEEN);

        assertEquals(1, result.attempts());
        ArgumentCaptor<UpdateItemRequest> request = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client, times(2)).updateItem(request.capture());
        UpdateItemRequest restart = request.getAllValues().get(1);
        assertTrue(restart.updateExpression().contains("REMOVE BLOQUEADO_ATE"));
        assertTrue(restart.conditionExpression().contains("attribute_not_exists(CHAVE)"));
    }

    @Test
    void retriesWhenAnotherCallRacesAndFailsClosedAfterThreeTries() {
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenThrow(conditionFailed())
                .thenThrow(conditionFailed())
                .thenReturn(attempts(2));

        assertEquals(2, store.registerFailure("k", NOW, 5, FIFTEEN, FIFTEEN).attempts());

        when(client.updateItem(any(UpdateItemRequest.class))).thenThrow(conditionFailed());
        assertThrows(IllegalStateException.class, () -> store.registerFailure("k", NOW, 5, FIFTEEN, FIFTEEN));
    }

    @Test
    void fifthAttemptWritesBlockFifteenMinutesAhead() {
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenReturn(attempts(5))
                .thenReturn(UpdateItemResponse.builder().build());

        FailureResult result = store.registerFailure("CPF#h", NOW, 5, FIFTEEN, FIFTEEN);

        assertEquals(5, result.attempts());
        assertEquals(Optional.of(NOW.plus(FIFTEEN)), result.blockedUntil());

        ArgumentCaptor<UpdateItemRequest> request = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client, times(2)).updateItem(request.capture());
        UpdateItemRequest block = request.getAllValues().get(1);
        assertTrue(block.updateExpression().contains("BLOQUEADO_ATE = :until"));
        assertEquals("2026-12-20T12:15:00.000Z", block.expressionAttributeValues().get(":until").s());
        assertTrue(block.conditionExpression().contains("attribute_not_exists(BLOQUEADO_ATE)"));
    }

    @Test
    void doesNotRenewAnActiveBlock() {
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenReturn(attempts(6))
                .thenThrow(conditionFailed());
        when(client.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder()
                .item(Map.of("BLOQUEADO_ATE", AttributeValue.builder().s("2026-12-20T12:05:00.000Z").build()))
                .build());

        FailureResult result = store.registerFailure("k", NOW, 5, FIFTEEN, FIFTEEN);

        assertEquals(Optional.of(Instant.parse("2026-12-20T12:05:00Z")), result.blockedUntil());
    }

    @Test
    void resetZeroesCounterOnlyWhenItExists() {
        when(client.updateItem(any(UpdateItemRequest.class)))
                .thenReturn(UpdateItemResponse.builder().build())
                .thenThrow(conditionFailed());

        store.reset("CPF#h", NOW);
        store.reset("CPF#none", NOW);

        ArgumentCaptor<UpdateItemRequest> request = ArgumentCaptor.forClass(UpdateItemRequest.class);
        verify(client, times(2)).updateItem(request.capture());
        UpdateItemRequest sent = request.getAllValues().get(0);
        assertEquals("attribute_exists(CHAVE)", sent.conditionExpression());
        assertTrue(sent.updateExpression().contains("REMOVE BLOQUEADO_ATE"));
        assertFalse(sent.expressionAttributeValues().isEmpty());
    }

    @Test
    void storeFailurePropagatesSoLoginFailsClosed() {
        when(client.getItem(any(GetItemRequest.class))).thenThrow(new IllegalStateException("dynamo down"));

        assertThrows(IllegalStateException.class, () -> store.blockedUntil("k", NOW));
    }
}
