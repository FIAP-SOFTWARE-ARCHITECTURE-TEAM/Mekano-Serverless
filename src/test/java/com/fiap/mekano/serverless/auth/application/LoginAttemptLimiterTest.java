package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.support.FakeHasher;
import com.fiap.mekano.serverless.auth.support.InMemoryLoginAttemptStore;
import com.fiap.mekano.serverless.auth.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cenários do bloco RN-064 de ACCEPTANCE_CRITERIA (RN-064-3). */
class LoginAttemptLimiterTest {

    private static final String CPF = "52998224725";

    private MutableClock clock;
    private InMemoryLoginAttemptStore store;
    private LoginAttemptLimiter limiter;
    private final FakeHasher hasher = new FakeHasher();

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-20T12:00:00Z"));
        store = new InMemoryLoginAttemptStore();
        limiter = new LoginAttemptLimiter(store, hasher, clock, 5, 15);
    }

    private void fail(AttemptScope scope, int times) {
        for (int i = 0; i < times; i++) {
            limiter.assertNotBlocked(scope);
            limiter.recordFailure(scope);
        }
    }

    @Test
    void fifthWrongAttemptBlocksCpfForFifteenMinutes() {
        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");

        fail(scope, 4);
        assertDoesNotThrow(() -> limiter.assertNotBlocked(scope));

        // a 5ª tentativa errada ainda é tratada como 401 pelo chamador; o bloqueio vale a partir da próxima
        limiter.assertNotBlocked(scope);
        limiter.recordFailure(scope);

        var blocked = assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));
        assertEquals(900, blocked.retryAfterSeconds());
    }

    @Test
    void blockedAttemptIsRefusedEvenWithCorrectCredentialAndDoesNotRenewBlock() {
        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");
        fail(scope, 5);

        clock.advance(Duration.ofMinutes(10));

        var first = assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));
        assertEquals(300, first.retryAfterSeconds());

        clock.advance(Duration.ofMinutes(4));

        var second = assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));
        assertEquals(60, second.retryAfterSeconds());
    }

    @Test
    void blockEndsAfterFifteenMinutesAndCounterRestarts() {
        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");
        fail(scope, 5);

        clock.advance(Duration.ofMinutes(15));

        assertDoesNotThrow(() -> limiter.assertNotBlocked(scope));
        limiter.recordSuccess(scope);
        assertEquals(0, store.attempts("CPF#" + hasher.hash(CPF)));

        // contador recomeça do zero: 4 erros não bloqueiam
        fail(scope, 4);
        assertDoesNotThrow(() -> limiter.assertNotBlocked(scope));
    }

    @Test
    void correctLoginBeforeLimitResetsCpfCounterButNotOrigin() {
        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");
        fail(scope, 3);

        limiter.recordSuccess(scope);

        assertEquals(0, store.attempts("CPF#" + hasher.hash(CPF)));
        assertEquals(3, store.attempts("ORIGEM#" + hasher.hash("10.0.0.1")));
    }

    @Test
    void counterIsByInactivity() {
        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");
        fail(scope, 4);

        clock.advance(Duration.ofMinutes(16));
        fail(scope, 4);

        assertDoesNotThrow(() -> limiter.assertNotBlocked(scope));
    }

    @Test
    void fiveWrongAttemptsFromSameOriginBlockOtherCpfsAndUsers() {
        for (int i = 0; i < 5; i++) {
            fail(AttemptScope.cpf("1000000000" + i, "10.0.0.9"), 1);
        }

        assertThrows(TooManyAttemptsException.class,
                () -> limiter.assertNotBlocked(AttemptScope.cpf(CPF, "10.0.0.9")));
        assertThrows(TooManyAttemptsException.class,
                () -> limiter.assertNotBlocked(AttemptScope.usuario("maria", "10.0.0.9")));
        assertThrows(TooManyAttemptsException.class,
                () -> limiter.assertNotBlocked(AttemptScope.originOnly("10.0.0.9")));
        assertDoesNotThrow(() -> limiter.assertNotBlocked(AttemptScope.cpf(CPF, "10.0.0.10")));
    }

    @Test
    void usernameCounterIsCaseInsensitiveAndTrimmed() {
        fail(AttemptScope.usuario("Maria ", "10.0.0.1"), 3);
        fail(AttemptScope.usuario("maria", "10.0.0.2"), 2);

        assertThrows(TooManyAttemptsException.class,
                () -> limiter.assertNotBlocked(AttemptScope.usuario("MARIA", "10.0.0.3")));
    }

    @Test
    void serviceLoginCountsOnlyByOrigin() {
        AttemptScope scope = AttemptScope.originOnly("10.0.0.1");
        fail(scope, 5);

        assertEquals(1, store.items.size());
        assertTrue(store.items.keySet().iterator().next().startsWith("ORIGEM#"));
        assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));

        // sucesso de serviço não mexe em contador de CPF ou usuário
        assertDoesNotThrow(() -> limiter.recordSuccess(scope));
    }

    @Test
    void missingOriginUsesFixedSentinelKey() {
        AttemptScope scope = AttemptScope.cpf(CPF, null);
        fail(scope, 5);

        assertEquals(2, store.items.size());
        assertTrue(store.items.containsKey("ORIGEM#desconhecida"));
        assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));
    }

    @Test
    void blankOriginServiceLoginIsLimitedBySentinel() {
        AttemptScope blankOrigin = AttemptScope.originOnly(" ");
        fail(blankOrigin, 5);

        assertEquals(1, store.items.size());
        assertTrue(store.items.containsKey("ORIGEM#desconhecida"));
        assertThrows(TooManyAttemptsException.class,
                () -> limiter.assertNotBlocked(AttemptScope.originOnly(null)));
    }

    @Test
    void keysNeverContainCpfUserOrOriginInClear() {
        limiter.recordFailure(AttemptScope.cpf(CPF, "203.0.113.7"));
        limiter.recordFailure(AttemptScope.usuario("maria", "203.0.113.7"));

        for (String key : store.items.keySet()) {
            assertFalse(key.contains(CPF));
            assertFalse(key.contains("maria"));
            assertFalse(key.contains("203.0.113.7"));
        }
        assertEquals(3, store.items.size());
    }

    @Test
    void retryAfterIsAtLeastOneSecond() {
        AttemptScope scope = AttemptScope.cpf(CPF, null);
        fail(scope, 5);

        clock.advance(Duration.ofMinutes(15).minusMillis(10));

        var blocked = assertThrows(TooManyAttemptsException.class, () -> limiter.assertNotBlocked(scope));
        assertEquals(1, blocked.retryAfterSeconds());
    }
}
