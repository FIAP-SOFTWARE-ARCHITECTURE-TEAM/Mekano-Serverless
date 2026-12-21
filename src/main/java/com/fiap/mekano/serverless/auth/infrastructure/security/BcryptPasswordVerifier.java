package com.fiap.mekano.serverless.auth.infrastructure.security;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.fiap.mekano.serverless.auth.domain.port.PasswordVerifier;
import jakarta.enterprise.context.ApplicationScoped;

import java.nio.charset.StandardCharsets;

/**
 * Verifica a senha contra o hash bcrypt de {@code usuarios_equipe.SENHA_HASH}.
 * O algoritmo é a definir pela task do Registry (DATA_MODEL §2.3.5); bcrypt é
 * a interpretação adotada aqui e precisa ser a mesma do cadastro.
 */
@ApplicationScoped
public class BcryptPasswordVerifier implements PasswordVerifier {

    /** Mesmo custo do hash do Registry (12), para o tempo constante ser comparável. */
    static final int COST = 12;

    /** Hash de um valor aleatório descartado: só gasta tempo. */
    private static final byte[] DUMMY_HASH = BCrypt.withDefaults()
            .hash(COST,"dummy-password-never-used".toCharArray())
            .clone();

    @Override
    public boolean matches(String rawPassword, String storedHash) {
        if (storedHash == null || storedHash.isBlank()) {
            return false;
        }

        try {
            return BCrypt.verifyer()
                    .verify(rawPassword.toCharArray(), storedHash.getBytes(StandardCharsets.UTF_8))
                    .verified;
        } catch (IllegalArgumentException malformedHash) {
            return false;
        }
    }

    @Override
    public void spendVerificationTime(String rawPassword) {
        BCrypt.verifyer().verify(rawPassword.toCharArray(), DUMMY_HASH);
    }
}
