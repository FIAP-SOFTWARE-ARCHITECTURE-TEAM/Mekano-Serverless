package com.fiap.mekano.serverless.auth.domain.exception;

public class AuthenticationFailedException extends RuntimeException {

    public AuthenticationFailedException() {
        super("AUTHENTICATION_FAILED");
    }
}
