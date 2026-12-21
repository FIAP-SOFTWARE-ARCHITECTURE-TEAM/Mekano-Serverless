package com.fiap.mekano.serverless.auth.domain.port;

public interface PasswordVerifier {

    boolean matches(String rawPassword, String storedHash);

    /** Gasta o mesmo tempo de uma verificação real, para usuário inexistente. */
    void spendVerificationTime(String rawPassword);
}
