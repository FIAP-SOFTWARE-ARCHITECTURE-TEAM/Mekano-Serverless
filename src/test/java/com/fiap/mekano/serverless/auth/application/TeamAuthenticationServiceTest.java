package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.domain.port.PasswordVerifier;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TeamAuthenticationServiceTest {

    private TeamUserRepository repository;
    private PasswordVerifier verifier;
    private TokenService tokenService;
    private LoginAttemptLimiter limiter;
    private TeamAuthenticationService service;

    @BeforeEach
    void setUp() {
        repository = mock(TeamUserRepository.class);
        verifier = mock(PasswordVerifier.class);
        tokenService = mock(TokenService.class);
        limiter = mock(LoginAttemptLimiter.class);
        when(tokenService.generate(any())).thenReturn("jwt-equipe");
        when(tokenService.expiresInSeconds()).thenReturn(900L);
        service = new TeamAuthenticationService(repository, verifier, tokenService, limiter);
    }

    private TeamUser user(String profile) {
        return new TeamUser(UUID.randomUUID(), "maria", "Maria Silva", "$2a$hash", profile);
    }

    @Test
    void shouldEmitTokenWithRegisteredProfile() {
        for (String profile : List.of("recepcionista", "mecanico", "almoxarife", "administrador")) {
            TeamUser user = user(profile);
            when(repository.findActiveByUsername("maria")).thenReturn(Optional.of(user));
            when(verifier.matches("segredo", "$2a$hash")).thenReturn(true);

            var result = service.authenticate(" maria ", "segredo", "10.0.0.1");

            assertEquals("jwt-equipe", result.accessToken());
            assertEquals(900L, result.expiresIn());

            ArgumentCaptor<TokenSubject> subject = ArgumentCaptor.forClass(TokenSubject.class);
            verify(tokenService, org.mockito.Mockito.atLeastOnce()).generate(subject.capture());
            TokenSubject last = subject.getValue();
            assertEquals(user.id().toString(), last.subject());
            assertEquals("Maria Silva", last.name());
            assertEquals(List.of(profile), last.groups());
        }

        verify(limiter, org.mockito.Mockito.times(4)).recordSuccess(AttemptScope.usuario("maria", "10.0.0.1"));
    }

    @Test
    void shouldReturnSameFailureForUnknownInactiveUserAndSpendTime() {
        when(repository.findActiveByUsername("ghost")).thenReturn(Optional.empty());

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("ghost", "x", "10.0.0.1"));

        verify(verifier).spendVerificationTime("x");
        verify(limiter).recordFailure(AttemptScope.usuario("ghost", "10.0.0.1"));
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldReturnSameFailureForWrongPassword() {
        when(repository.findActiveByUsername("maria")).thenReturn(Optional.of(user("mecanico")));
        when(verifier.matches("errada", "$2a$hash")).thenReturn(false);

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("maria", "errada", null));

        verify(limiter).recordFailure(AttemptScope.usuario("maria", null));
        verify(limiter, never()).recordSuccess(any());
    }

    @Test
    void shouldRefuseProfileOutsideTheFourAllowedValues() {
        when(repository.findActiveByUsername("maria")).thenReturn(Optional.of(user("cliente")));
        when(verifier.matches("ok", "$2a$hash")).thenReturn(true);

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("maria", "ok", null));

        when(repository.findActiveByUsername("maria")).thenReturn(Optional.of(user(null)));
        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("maria", "ok", null));
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldRejectMissingFieldsWithoutCounting() {
        assertEquals("USUARIO_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate(null, "x", null)).getMessage());
        assertEquals("USUARIO_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate("  ", "x", null)).getMessage());
        assertEquals("SENHA_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate("maria", null, null)).getMessage());
        assertEquals("SENHA_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate("maria", "", null)).getMessage());

        verifyNoInteractions(limiter, repository);
    }

    @Test
    void shouldRefuseWhenBlockedWithoutReadingRegistry() {
        doThrow(new TooManyAttemptsException(60)).when(limiter).assertNotBlocked(any());

        assertThrows(TooManyAttemptsException.class, () -> service.authenticate("maria", "certa", "10.0.0.1"));

        verifyNoInteractions(repository, verifier, tokenService);
        assertNull(null);
    }
}
