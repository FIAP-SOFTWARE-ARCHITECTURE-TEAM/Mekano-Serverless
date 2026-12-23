package com.fiap.mekano.serverless.auth.domain.port;

public interface AttemptKeyHasher {

    /** HMAC-SHA256 em hexadecimal; CPF, usuário e origem nunca tocam a tabela em claro. */
    String hash(String value);
}
