package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.domain.port.ServiceSecretStore;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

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

class ServiceAuthenticationServiceTest {

    private ServiceSecretStore store;
    private TokenService tokenService;
    private LoginAttemptLimiter limiter;
    private ServiceAuthenticationService service;

    @BeforeEach
    void setUp() {
        store = mock(ServiceSecretStore.class);
        tokenService = mock(TokenService.class);
        limiter = mock(LoginAttemptLimiter.class);
        when(tokenService.generate(any())).thenReturn("jwt-servico");
        when(tokenService.expiresInSeconds()).thenReturn(900L);
        service = new ServiceAuthenticationService(
                store, tokenService, limiter, "execution, registry,billing,os,supplies-purchase,estoque");
    }

    @Test
    void shouldEmitServiceTokenForCorrectIdentifierAndSecret() {
        when(store.findSecret("execution")).thenReturn(Optional.of("s3cr3t"));

        var result = service.authenticate("execution", "s3cr3t", "10.0.0.1");

        assertEquals("jwt-servico", result.accessToken());

        ArgumentCaptor<TokenSubject> subject = ArgumentCaptor.forClass(TokenSubject.class);
        verify(tokenService).generate(subject.capture());
        assertEquals("service:execution", subject.getValue().subject());
        assertNull(subject.getValue().name());
        assertEquals(List.of("service:execution"), subject.getValue().groups());
        verify(limiter).assertNotBlocked(AttemptScope.originOnly("10.0.0.1"));
    }

    @Test
    void shouldAcceptPrefixedIdentifier() {
        when(store.findSecret("supplies-purchase")).thenReturn(Optional.of("abc"));

        service.authenticate(" Service:Supplies-Purchase ", "abc", null);

        verify(store).findSecret("supplies-purchase");
    }

    @Test
    void shouldFailWithSameResponseForWrongSecret() {
        when(store.findSecret("execution")).thenReturn(Optional.of("s3cr3t"));

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("execution", "errado", "10.0.0.1"));

        verify(limiter).recordFailure(AttemptScope.originOnly("10.0.0.1"));
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldFailForUnknownIdentifierWithoutQueryingSecretsManager() {
        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("billingx", "x", "10.0.0.1"));

        verify(store, never()).findSecret(any());
        verify(limiter).recordFailure(AttemptScope.originOnly("10.0.0.1"));
    }

    @Test
    void shouldNeverIssueTheInternalAuthProfileEvenIfConfigured() {
        var configured = new ServiceAuthenticationService(store, tokenService, limiter, "auth,execution");
        when(store.findSecret("auth")).thenReturn(Optional.of("x"));

        assertThrows(AuthenticationFailedException.class, () -> configured.authenticate("service:auth", "x", null));
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldFailWhenSecretIsMissingOrEmptyInSecretsManager() {
        when(store.findSecret("os")).thenReturn(Optional.empty());
        when(store.findSecret("estoque")).thenReturn(Optional.of(""));

        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("os", "x", null));
        assertThrows(AuthenticationFailedException.class, () -> service.authenticate("estoque", "x", null));
    }

    @Test
    void shouldRejectMissingFieldsWithoutCounting() {
        assertEquals("IDENTIFICADOR_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate(" ", "x", null)).getMessage());
        assertEquals("IDENTIFICADOR_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate(null, "x", null)).getMessage());
        assertEquals("SEGREDO_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate("os", "", null)).getMessage());
        assertEquals("SEGREDO_REQUIRED",
                assertThrows(InvalidRequestException.class, () -> service.authenticate("os", null, null)).getMessage());

        verifyNoInteractions(limiter, store);
    }

    @Test
    void shouldRefuseWhenOriginIsBlockedWithoutReadingSecrets() {
        doThrow(new TooManyAttemptsException(30)).when(limiter).assertNotBlocked(any());

        assertThrows(TooManyAttemptsException.class, () -> service.authenticate("execution", "s3cr3t", "10.0.0.1"));

        verifyNoInteractions(store, tokenService);
    }
}
