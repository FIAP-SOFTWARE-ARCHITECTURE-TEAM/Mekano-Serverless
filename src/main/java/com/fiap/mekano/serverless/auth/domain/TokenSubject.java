package com.fiap.mekano.serverless.auth.domain;

import java.util.List;

/**
 * Dados do token (SECURITY §1.1 e §1.2): cliente, equipe ou serviço.
 * {@code name} é nulo no token de serviço, que não leva o claim.
 */
public record TokenSubject(
        String subject,
        String name,
        List<String> groups
) {
}
