package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.Customer;

public interface TokenService {

    String generate(Customer customer);

    long expiresInSeconds();
}
