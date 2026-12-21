package com.fiap.mekano.serverless.auth.infrastructure.aws;

import com.fiap.mekano.serverless.auth.domain.FailureResult;
import com.fiap.mekano.serverless.auth.domain.port.LoginAttemptStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;

/**
 * Tabela DynamoDB {@code login_tentativas} (DATA_MODEL §2.6, proposta).
 * Só {@code GetItem} e {@code UpdateItem} (a permissão da Lambda cobre só estes). A função confere {@code BLOQUEADO_ATE} em
 * vez de confiar na remoção por TTL, que tem atraso.
 */
@ApplicationScoped
public class DynamoLoginAttemptStore implements LoginAttemptStore {

    /** Formato de largura fixa: a ordem lexicográfica é a ordem do tempo. */
    private static final DateTimeFormatter ISO = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
            .withZone(ZoneOffset.UTC);

    private static final int MAX_RETRIES = 3;

    private final DynamoDbClient client;
    private final String table;

    @Inject
    public DynamoLoginAttemptStore(
            DynamoDbClient client,
            @ConfigProperty(name = "mekano.auth.attempts.table") String table
    ) {
        this.client = client;
        this.table = table;
    }

    @Override
    public Optional<Instant> blockedUntil(String key, Instant now) {
        Map<String, AttributeValue> item = client.getItem(GetItemRequest.builder()
                .tableName(table)
                .key(key(key))
                .consistentRead(true)
                .build()).item();

        if (item == null || !item.containsKey("BLOQUEADO_ATE")) {
            return Optional.empty();
        }

        Instant until = Instant.parse(item.get("BLOQUEADO_ATE").s());
        return until.isAfter(now) ? Optional.of(until) : Optional.empty();
    }

    @Override
    public FailureResult registerFailure(String key, Instant now, int maxAttempts,
                                         Duration window, Duration lock) {
        int attempts = increment(key, now, window);

        if (attempts < maxAttempts) {
            return new FailureResult(attempts, Optional.empty());
        }

        Instant until = now.plus(lock);

        try {
            client.updateItem(UpdateItemRequest.builder()
                    .tableName(table)
                    .key(key(key))
                    .updateExpression("SET BLOQUEADO_ATE = :until, #ttl = :ttl")
                    .conditionExpression("attribute_not_exists(BLOQUEADO_ATE) OR BLOQUEADO_ATE <= :now")
                    .expressionAttributeNames(Map.of("#ttl", "TTL"))
                    .expressionAttributeValues(Map.of(
                            ":until", s(ISO.format(until)),
                            ":ttl", n(until.getEpochSecond()),
                            ":now", s(ISO.format(now))
                    ))
                    .build());
            return new FailureResult(attempts, Optional.of(until));
        } catch (ConditionalCheckFailedException alreadyBlocked) {
            // Bloqueio ativo (corrida): não renova.
            return new FailureResult(attempts, blockedUntil(key, now));
        }
    }

    @Override
    public void reset(String key, Instant now) {
        try {
            client.updateItem(UpdateItemRequest.builder()
                    .tableName(table)
                    .key(key(key))
                    .updateExpression("SET TENTATIVAS = :zero, ATUALIZADO_EM = :now REMOVE BLOQUEADO_ATE")
                    .conditionExpression("attribute_exists(CHAVE)")
                    .expressionAttributeValues(Map.of(
                            ":zero", n(0),
                            ":now", s(ISO.format(now))
                    ))
                    .build());
        } catch (ConditionalCheckFailedException noCounter) {
            // Nunca houve erro para esta chave: nada a zerar.
        }
    }

    /** Soma 1 se o contador está ativo; senão (inexistente ou parado há {@code window}) recomeça em 1. */
    private int increment(String key, Instant now, Duration window) {
        String nowIso = ISO.format(now);
        String staleLimit = ISO.format(now.minus(window));
        AttributeValue ttl = n(now.plus(window).getEpochSecond());

        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            try {
                var response = client.updateItem(UpdateItemRequest.builder()
                        .tableName(table)
                        .key(key(key))
                        .updateExpression("SET TENTATIVAS = TENTATIVAS + :one, ATUALIZADO_EM = :now, #ttl = :ttl")
                        .conditionExpression("attribute_exists(CHAVE) AND ATUALIZADO_EM > :stale")
                        .expressionAttributeNames(Map.of("#ttl", "TTL"))
                        .expressionAttributeValues(Map.of(
                                ":one", n(1),
                                ":now", s(nowIso),
                                ":ttl", ttl,
                                ":stale", s(staleLimit)
                        ))
                        .returnValues(ReturnValue.UPDATED_NEW)
                        .build());
                return Integer.parseInt(response.attributes().get("TENTATIVAS").n());
            } catch (ConditionalCheckFailedException missingOrStale) {
                // segue para recomeçar o contador
            }

            try {
                client.updateItem(UpdateItemRequest.builder()
                        .tableName(table)
                        .key(key(key))
                        .updateExpression("SET TENTATIVAS = :one, ATUALIZADO_EM = :now, #ttl = :ttl REMOVE BLOQUEADO_ATE")
                        .conditionExpression("attribute_not_exists(CHAVE) OR ATUALIZADO_EM <= :stale")
                        .expressionAttributeNames(Map.of("#ttl", "TTL"))
                        .expressionAttributeValues(Map.of(
                                ":one", n(1),
                                ":now", s(nowIso),
                                ":ttl", ttl,
                                ":stale", s(staleLimit)
                        ))
                        .build());
                return 1;
            } catch (ConditionalCheckFailedException raced) {
                // outra chamada criou o item entre os dois passos: tenta de novo
            }
        }

        throw new IllegalStateException("Falha ao registrar tentativa de login");
    }

    private static Map<String, AttributeValue> key(String key) {
        return Map.of("CHAVE", s(key));
    }

    private static AttributeValue s(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue n(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }
}
