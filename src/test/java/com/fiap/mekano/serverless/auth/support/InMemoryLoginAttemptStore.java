package com.fiap.mekano.serverless.auth.support;

import com.fiap.mekano.serverless.auth.domain.FailureResult;
import com.fiap.mekano.serverless.auth.domain.port.LoginAttemptStore;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Mesma semântica da tabela DynamoDB, em memória (contador por inatividade, bloqueio sem renovação). */
public class InMemoryLoginAttemptStore implements LoginAttemptStore {

    public static final class Item {
        public int attempts;
        public Instant updatedAt;
        public Instant blockedUntil;
    }

    public final Map<String, Item> items = new HashMap<>();

    @Override
    public Optional<Instant> blockedUntil(String key, Instant now) {
        Item item = items.get(key);
        return item != null && item.blockedUntil != null && item.blockedUntil.isAfter(now)
                ? Optional.of(item.blockedUntil)
                : Optional.empty();
    }

    @Override
    public FailureResult registerFailure(String key, Instant now, int maxAttempts,
                                         Duration window, Duration lock) {
        Item item = items.get(key);

        if (item == null || !item.updatedAt.isAfter(now.minus(window))) {
            item = new Item();
            item.attempts = 0;
            items.put(key, item);
        }

        item.attempts++;
        item.updatedAt = now;

        if (item.attempts >= maxAttempts
                && (item.blockedUntil == null || !item.blockedUntil.isAfter(now))) {
            item.blockedUntil = now.plus(lock);
            return new FailureResult(item.attempts, Optional.of(item.blockedUntil));
        }

        return new FailureResult(item.attempts, blockedUntil(key, now));
    }

    @Override
    public void reset(String key, Instant now) {
        Item item = items.get(key);
        if (item != null) {
            item.attempts = 0;
            item.updatedAt = now;
            item.blockedUntil = null;
        }
    }

    public int attempts(String key) {
        Item item = items.get(key);
        return item == null ? 0 : item.attempts;
    }
}
