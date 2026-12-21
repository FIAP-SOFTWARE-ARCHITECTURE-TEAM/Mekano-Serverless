package com.fiap.mekano.serverless.auth.infrastructure.aws;

import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import com.fiap.mekano.serverless.auth.domain.port.ServiceSecretStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Optional;

/** Um segredo por serviço: {@code <prefixo><nome>} (nome proposto, SECURITY §1.2). */
@ApplicationScoped
public class SecretsManagerServiceSecretStore implements ServiceSecretStore {

    private final SecretReader reader;
    private final String prefix;

    @Inject
    public SecretsManagerServiceSecretStore(
            SecretReader reader,
            @ConfigProperty(name = "mekano.auth.service-secret-prefix") String prefix
    ) {
        this.reader = reader;
        this.prefix = prefix;
    }

    @Override
    public Optional<String> findSecret(String serviceName) {
        return reader.find(prefix + serviceName);
    }
}
