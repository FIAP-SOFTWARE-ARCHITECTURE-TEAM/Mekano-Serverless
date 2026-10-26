package com.fiap.mekano.serverless.auth.domain.port;

public interface SecretProvider {

    String getSecret(String secretId);
}
