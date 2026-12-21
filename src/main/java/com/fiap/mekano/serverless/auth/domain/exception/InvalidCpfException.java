package com.fiap.mekano.serverless.auth.domain.exception;

public class InvalidCpfException extends InvalidRequestException {

    public InvalidCpfException(String code) {
        super(code);
    }
}
