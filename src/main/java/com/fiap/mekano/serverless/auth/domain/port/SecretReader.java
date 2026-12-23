package com.fiap.mekano.serverless.auth.domain.port;

import java.util.Optional;

public interface SecretReader {

    /** Valor do segredo (texto), ou vazio se ele não existe. */
    Optional<String> find(String secretId);
}
