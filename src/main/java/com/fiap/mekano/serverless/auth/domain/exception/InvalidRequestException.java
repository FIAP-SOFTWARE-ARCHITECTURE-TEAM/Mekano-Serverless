package com.fiap.mekano.serverless.auth.domain.exception;

/** Erro de formato do pedido (400). Não conta como tentativa de login (RN-064). */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String code) {
        super(code);
    }
}
