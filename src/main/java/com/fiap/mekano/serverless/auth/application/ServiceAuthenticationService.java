package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.port.ServiceSecretStore;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Login de serviço por identificador e segredo do Secrets Manager (RN-063-3,
 * rota proposta {@code POST /auth/token/servico}). Limitado só pela origem
 * (RN-064-5, interpretação proposta).
 */
@ApplicationScoped
public class ServiceAuthenticationService {

    static final String PREFIX = "service:";

    /** Perfil interno da própria função (ADR-025): nunca é emitido por este login. */
    static final String RESERVED = "auth";

    private final ServiceSecretStore secretStore;
    private final TokenService tokenService;
    private final LoginAttemptLimiter limiter;
    private final Set<String> knownServices;

    @Inject
    public ServiceAuthenticationService(
            ServiceSecretStore secretStore,
            TokenService tokenService,
            LoginAttemptLimiter limiter,
            @ConfigProperty(name = "mekano.auth.services") String services
    ) {
        this.secretStore = secretStore;
        this.tokenService = tokenService;
        this.limiter = limiter;
        this.knownServices = Arrays.stream(services.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.toLowerCase(Locale.ROOT))
                .filter(value -> !RESERVED.equals(value))
                .collect(Collectors.toUnmodifiableSet());
    }

    public AuthenticationResult authenticate(String identificador, String segredo, String origin) {
        if (identificador == null || identificador.isBlank()) {
            throw new InvalidRequestException("IDENTIFICADOR_REQUIRED");
        }
        if (segredo == null || segredo.isEmpty()) {
            throw new InvalidRequestException("SEGREDO_REQUIRED");
        }

        AttemptScope scope = AttemptScope.originOnly(origin);

        limiter.assertNotBlocked(scope);

        String name = normalize(identificador);

        try {
            verify(name, segredo);
        } catch (AuthenticationFailedException exception) {
            limiter.recordFailure(scope);
            throw exception;
        }

        String profile = PREFIX + name;
        String token = tokenService.generate(new TokenSubject(profile, null, List.of(profile)));

        return new AuthenticationResult(token, tokenService.expiresInSeconds());
    }

    private void verify(String name, String segredo) {
        // Identificador desconhecido não consulta o Secrets Manager.
        Optional<String> stored = knownServices.contains(name)
                ? secretStore.findSecret(name)
                : Optional.empty();

        boolean matches = constantTimeEquals(stored.orElse(""), segredo);

        if (stored.isEmpty() || stored.get().isEmpty() || !matches) {
            throw new AuthenticationFailedException();
        }
    }

    /** Aceita {@code execution} ou {@code service:execution}. */
    private String normalize(String identificador) {
        String value = identificador.trim().toLowerCase(Locale.ROOT);
        return value.startsWith(PREFIX) ? value.substring(PREFIX.length()) : value;
    }

    private boolean constantTimeEquals(String expected, String provided) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] a = digest.digest(expected.getBytes(StandardCharsets.UTF_8));
            byte[] b = digest.digest(provided.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(a, b);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponível", exception);
        }
    }
}
