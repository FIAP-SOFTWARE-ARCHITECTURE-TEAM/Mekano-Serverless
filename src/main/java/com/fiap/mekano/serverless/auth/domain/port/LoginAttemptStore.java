package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.FailureResult;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

public interface LoginAttemptStore {

    /** Fim do bloqueio, se a chave está bloqueada em {@code now}. */
    Optional<Instant> blockedUntil(String key, Instant now);

    /**
     * Soma uma tentativa errada de forma atômica. O contador é por inatividade:
     * sem erro por {@code window} ele recomeça. Na tentativa {@code maxAttempts}
     * grava o bloqueio por {@code lock}, sem renovar um bloqueio já ativo.
     */
    FailureResult registerFailure(String key, Instant now, int maxAttempts,
                                  Duration window, Duration lock);

    /** Zera o contador (login correto). */
    void reset(String key, Instant now);
}
