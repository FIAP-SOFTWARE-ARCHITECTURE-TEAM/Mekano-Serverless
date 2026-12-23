package com.fiap.mekano.serverless.auth.support;

import com.fiap.mekano.serverless.auth.domain.port.AttemptKeyHasher;

/** Hash determinístico e legível só para os testes; nunca devolve o valor em claro. */
public class FakeHasher implements AttemptKeyHasher {

    @Override
    public String hash(String value) {
        return "h" + Integer.toHexString(value.hashCode());
    }
}
