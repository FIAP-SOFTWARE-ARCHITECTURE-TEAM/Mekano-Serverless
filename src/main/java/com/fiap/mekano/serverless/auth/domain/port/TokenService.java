package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.TokenSubject;

public interface TokenService {

    String generate(TokenSubject subject);

    long expiresInSeconds();
}
