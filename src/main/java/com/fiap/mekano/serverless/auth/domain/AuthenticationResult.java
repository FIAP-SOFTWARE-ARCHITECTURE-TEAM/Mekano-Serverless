package com.fiap.mekano.serverless.auth.domain;

public record AuthenticationResult(
        String accessToken,
        long expiresIn
) {
}
