package com.fiap.mekano.serverless.auth.domain.port;

import com.fiap.mekano.serverless.auth.domain.TeamUser;

import java.util.Optional;

public interface TeamUserRepository {

    /** Só devolve usuário ativo (RN-063). */
    Optional<TeamUser> findActiveByUsername(String username);
}
