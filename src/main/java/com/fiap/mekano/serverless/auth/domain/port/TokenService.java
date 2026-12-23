package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.TokenSubject;

public interface TokenService {

    String generate(TokenSubject subject);

    /** Token com validade própria (o {@code service:auth} das chamadas ao Registry). */
    String generate(TokenSubject subject, long ttlSeconds);

    long expiresInSeconds();
}
