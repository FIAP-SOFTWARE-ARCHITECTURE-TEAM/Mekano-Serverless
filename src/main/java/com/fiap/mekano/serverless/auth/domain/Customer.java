package com.fiap.mekano.serverless.auth.domain;

import java.util.List;
import java.util.UUID;

public record Customer(
        UUID id,
        String cpf,
        String name,
        String status,
        List<String> roles
) {
}
