package com.fiap.mekano.serverless.auth.domain;

import java.util.UUID;

/** Usuário da equipe lido de {@code usuarios_equipe} (DATA_MODEL §2.3.5, proposto). */
public record TeamUser(
        UUID id,
        String username,
        String name,
        String passwordHash,
        String profile
) {
}
