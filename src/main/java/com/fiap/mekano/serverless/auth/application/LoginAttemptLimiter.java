package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.FailureResult;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.domain.port.AttemptKeyHasher;
import com.fiap.mekano.serverless.auth.domain.port.LoginAttemptStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Limite de tentativas de login (RN-064, CR-008): 5 tentativas erradas para o
 * mesmo CPF ou usuário, ou da mesma origem, bloqueiam por 15 minutos.
 * Contadores independentes; qualquer um que chegue ao limite bloqueia.
 * Falha de acesso à tabela propaga (falha fechada: login recusado com 500).
 */
@ApplicationScoped
public class LoginAttemptLimiter {

    private static final Logger LOG = Logger.getLogger(LoginAttemptLimiter.class);

    static final String UNKNOWN_ORIGIN_KEY = "ORIGEM#desconhecida";

    private final LoginAttemptStore store;
    private final AttemptKeyHasher hasher;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration lock;

    @Inject
    public LoginAttemptLimiter(
            LoginAttemptStore store,
            AttemptKeyHasher hasher,
            Clock clock,
            @ConfigProperty(name = "mekano.auth.attempts.max") int maxAttempts,
            @ConfigProperty(name = "mekano.auth.attempts.lock-minutes") long lockMinutes
    ) {
        this.store = store;
        this.hasher = hasher;
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.lock = Duration.ofMinutes(lockMinutes);
    }

    /** Consulta o bloqueio ANTES de ler o Registry ou o Secrets Manager. */
    public void assertNotBlocked(AttemptScope scope) {
        Instant now = clock.instant();
        Instant latest = null;

        for (String key : keys(scope)) {
            Optional<Instant> until = store.blockedUntil(key, now);
            if (until.isPresent() && (latest == null || until.get().isAfter(latest))) {
                latest = until.get();
            }
        }

        if (latest != null) {
            long seconds = Math.max(1, (long) Math.ceil(
                    Duration.between(now, latest).toMillis() / 1000.0));
            throw new TooManyAttemptsException(seconds);
        }
    }

    /** Conta um 401 AUTHENTICATION_FAILED nos dois contadores. */
    public void recordFailure(AttemptScope scope) {
        Instant now = clock.instant();

        for (String key : keys(scope)) {
            FailureResult result = store.registerFailure(key, now, maxAttempts, lock, lock);
            if (result.blockedUntil().isPresent() && result.attempts() == maxAttempts) {
                // Sem CPF, usuário, origem nem hash no log; a métrica sai de filtro sobre esta linha.
                LOG.warnf("LOGIN_BLOCK_STARTED scope=%s", key.substring(0, key.indexOf('#')));
            }
        }
    }

    /** Login correto zera o contador do CPF ou usuário (a origem não zera). */
    public void recordSuccess(AttemptScope scope) {
        if (scope.kind() != null) {
            store.reset(subjectKey(scope), clock.instant());
        }
    }

    private List<String> keys(AttemptScope scope) {
        List<String> keys = new ArrayList<>(2);
        if (scope.kind() != null) {
            keys.add(subjectKey(scope));
        }
        // Sem origem, a chave sentinela fixa evita limite sem chave (fail-open).
        if (scope.origin() != null && !scope.origin().isBlank()) {
            keys.add("ORIGEM#" + hasher.hash(scope.origin().trim()));
        } else {
            keys.add(UNKNOWN_ORIGIN_KEY);
        }
        return keys;
    }

    private String subjectKey(AttemptScope scope) {
        String value = scope.subjectValue().trim().toLowerCase(Locale.ROOT);
        return scope.kind().name() + "#" + hasher.hash(value);
    }
}
