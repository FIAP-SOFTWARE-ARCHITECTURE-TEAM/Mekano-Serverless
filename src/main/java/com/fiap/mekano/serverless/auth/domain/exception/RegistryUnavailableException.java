package com.fiap.mekano.serverless.auth.domain.exception;

/**
 * O Registry não respondeu, ou respondeu algo inesperado (ADR-025): 503, sem
 * contar como tentativa errada (RN-064). A mensagem leva só o status ou o tipo
 * do erro: nunca CPF, usuário, senha, token nem corpo da resposta.
 */
public class RegistryUnavailableException extends RuntimeException {

    public RegistryUnavailableException(String reason) {
        super(reason);
    }
}
