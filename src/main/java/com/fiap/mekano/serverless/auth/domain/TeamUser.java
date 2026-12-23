package com.fiap.mekano.serverless.auth.domain;

import java.util.UUID;

/** Usuário da equipe com a senha já conferida pelo Registry (API_CONTRACTS 4.13). */
public record TeamUser(
        UUID id,
        String name,
        String profile
) {
}
