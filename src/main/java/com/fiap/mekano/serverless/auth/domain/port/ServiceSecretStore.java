package com.fiap.mekano.serverless.auth.domain.port;

import java.util.Optional;

public interface ServiceSecretStore {

    /** Segredo do serviço no Secrets Manager (RN-063-3), se existir. */
    Optional<String> findSecret(String serviceName);
}
