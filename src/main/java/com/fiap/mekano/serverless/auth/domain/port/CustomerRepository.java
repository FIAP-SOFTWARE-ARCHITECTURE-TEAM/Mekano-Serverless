package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.Customer;

import java.util.Optional;

public interface CustomerRepository {

    /**
     * Vazio quando o CPF não tem cadastro. Lança
     * {@code RegistryUnavailableException} quando não há resposta confiável.
     */
    Optional<Customer> findByCpf(String cpf);
}
