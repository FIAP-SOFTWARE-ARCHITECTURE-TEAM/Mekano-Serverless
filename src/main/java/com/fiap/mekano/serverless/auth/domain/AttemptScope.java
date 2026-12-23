package com.fiap.mekano.serverless.auth.domain;

/**
 * Chaves de contagem de uma tentativa de login (RN-064): CPF ou usuário
 * (nulos no login de serviço, que conta só pela origem) e a origem (IP).
 */
public record AttemptScope(
        Kind kind,
        String subjectValue,
        String origin
) {

    public enum Kind { CPF, USUARIO }

    public static AttemptScope cpf(String cpf, String origin) {
        return new AttemptScope(Kind.CPF, cpf, origin);
    }

    public static AttemptScope usuario(String usuario, String origin) {
        return new AttemptScope(Kind.USUARIO, usuario, origin);
    }

    public static AttemptScope originOnly(String origin) {
        return new AttemptScope(null, null, origin);
    }
}
