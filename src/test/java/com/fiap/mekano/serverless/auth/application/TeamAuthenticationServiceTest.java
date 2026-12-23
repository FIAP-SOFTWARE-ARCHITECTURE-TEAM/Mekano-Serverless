package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.exception.RegistryUnavailableException;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    private TokenService tokenService;
    private LoginAttemptLimiter limiter;
    private TeamAuthenticationService service;

    @BeforeEach
    void setUp() {
        repository = mock(TeamUserRepository.class);
        tokenService = mock(TokenService.class);
        limiter = mock(LoginAttemptLimiter.class);
        when(tokenService.generate(any())).thenReturn("jwt-equipe");
        when(tokenService.expiresInSeconds()).thenReturn(900L);
        service = new TeamAuthenticationService(repository, tokenService, limiter);
    }

    private TeamUser user(String profile) {
        return new TeamUser(UUID.randomUUID(), "Maria Silva", profile);
    }

    @Test
    void shouldEmitTokenWithRegisteredProfile() {
        for (String profile : List.of("recepcionista", "mecanico", "almoxarife", "administrador")) {
            TeamUser user = user(profile);
            when(repository.authenticate("maria", "segredo")).thenReturn(Optional.of(user));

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
    void shouldFailAndCountWhenRegistryRefusesTheCredential() {
        when(repository.authenticate("maria", "errada")).thenReturn(Optional.empty());

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("maria", "errada", null));

        verify(limiter).recordFailure(AttemptScope.usuario("maria", null));
        verify(limiter, never()).recordSuccess(any());
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldNotCountWhenRegistryIsUnavailable() {
        when(repository.authenticate("maria", "x")).thenThrow(new RegistryUnavailableException("timeout"));

        assertThrows(RegistryUnavailableException.class, () -> service.authenticate("maria", "x", "10.0.0.1"));

        verify(limiter, never()).recordFailure(any());
        verify(limiter, never()).recordSuccess(any());
    }

    @Test
    void shouldRefuseProfileOutsideTheFourAllowedValues() {
        when(repository.authenticate("maria", "ok")).thenReturn(Optional.of(user("cliente")));

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("maria", "ok", null));

        when(repository.authenticate("maria", "ok")).thenReturn(Optional.of(user(null)));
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

        verifyNoInteractions(repository, tokenService);
    }
}
