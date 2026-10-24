package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.Customer;

import java.util.Optional;

public interface CustomerRepository {

    Optional<Customer> findByCpf(String cpf);
}
