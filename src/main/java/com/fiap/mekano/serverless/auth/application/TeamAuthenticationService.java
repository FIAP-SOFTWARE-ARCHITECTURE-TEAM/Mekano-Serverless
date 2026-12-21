package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.port.PasswordVerifier;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Login da equipe por usuário e senha (RN-063-2, rota proposta
 * {@code POST /auth/token/equipe}) com limite de tentativas (RN-064-5).
 */
@ApplicationScoped
public class TeamAuthenticationService {

    static final Set<String> PROFILES =
            Set.of("recepcionista", "mecanico", "almoxarife", "administrador");

    private final TeamUserRepository repository;
    private final PasswordVerifier passwordVerifier;
    private final TokenService tokenService;
    private final LoginAttemptLimiter limiter;

    @Inject
    public TeamAuthenticationService(
            TeamUserRepository repository,
            PasswordVerifier passwordVerifier,
            TokenService tokenService,
            LoginAttemptLimiter limiter
    ) {
        this.repository = repository;
        this.passwordVerifier = passwordVerifier;
        this.tokenService = tokenService;
        this.limiter = limiter;
    }

    public AuthenticationResult authenticate(String usuario, String senha, String origin) {
        if (usuario == null || usuario.isBlank()) {
            throw new InvalidRequestException("USUARIO_REQUIRED");
        }
        if (senha == null || senha.isEmpty()) {
            throw new InvalidRequestException("SENHA_REQUIRED");
        }

        String username = usuario.trim();
        AttemptScope scope = AttemptScope.usuario(username, origin);

        limiter.assertNotBlocked(scope);

        TeamUser user;
        try {
            user = verify(username, senha);
        } catch (AuthenticationFailedException exception) {
            limiter.recordFailure(scope);
            throw exception;
        }

        limiter.recordSuccess(scope);

        String token = tokenService.generate(new TokenSubject(
                user.id().toString(),
                user.name(),
                List.of(user.profile())
        ));

        return new AuthenticationResult(token, tokenService.expiresInSeconds());
    }

    private TeamUser verify(String username, String senha) {
        Optional<TeamUser> found = repository.findActiveByUsername(username);

        if (found.isEmpty()) {
            // Usuário inexistente ou inativo: mesmo tempo e mesma resposta da senha errada.
            passwordVerifier.spendVerificationTime(senha);
            throw new AuthenticationFailedException();
        }

        TeamUser user = found.get();

        if (!passwordVerifier.matches(senha, user.passwordHash())
                || user.profile() == null
                || !PROFILES.contains(user.profile())) {
            throw new AuthenticationFailedException();
        }

        return user;
    }
}
