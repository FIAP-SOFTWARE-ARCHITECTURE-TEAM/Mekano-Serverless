package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.TeamUser;

import java.util.Optional;

public interface TeamUserRepository {

    /**
     * Confere usuário e senha no Registry. Vazio para usuário inexistente,
     * inativo ou senha errada (RN-063). Lança
     * {@code RegistryUnavailableException} quando não há resposta confiável.
     */
    Optional<TeamUser> authenticate(String username, String password);
}
