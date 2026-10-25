package com.fiap.mekano.serverless.auth.domain.exception;

public class InvalidCpfException extends RuntimeException {

    public InvalidCpfException(String code) {
        super(code);
    }
}
