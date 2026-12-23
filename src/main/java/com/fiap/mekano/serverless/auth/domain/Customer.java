package com.fiap.mekano.serverless.auth.domain;

import java.util.UUID;

/** Cliente devolvido pelo Registry (API_CONTRACTS 4.12). */
public record Customer(
        UUID id,
        String name,
        boolean active,
        String profile
) {
}
