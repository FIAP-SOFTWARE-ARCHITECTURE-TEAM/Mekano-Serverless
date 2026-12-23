package com.fiap.mekano.serverless.auth.domain.exception;

/** Bloqueio por tentativas erradas (RN-064, ERR-079 proposto): resposta 429. */
public class TooManyAttemptsException extends RuntimeException {

    private final long retryAfterSeconds;

    public TooManyAttemptsException(long retryAfterSeconds) {
        super("TOO_MANY_ATTEMPTS");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
