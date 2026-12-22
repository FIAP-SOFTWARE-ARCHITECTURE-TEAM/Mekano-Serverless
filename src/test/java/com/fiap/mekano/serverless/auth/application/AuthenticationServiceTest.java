package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidCpfException;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class AuthenticationServiceTest {

    private static final String CPF = "52998224725";

    private final CpfValidator cpfValidator = new CpfValidator();
    private CustomerRepository repository;
    private TokenService tokenService;
    private LoginAttemptLimiter limiter;

    @BeforeEach
    void setUp() {
        repository = mock(CustomerRepository.class);
        tokenService = mock(TokenService.class);
        limiter = mock(LoginAttemptLimiter.class);
        when(tokenService.generate(any())).thenReturn("jwt-token");
        when(tokenService.expiresInSeconds()).thenReturn(900L);
    }

    private AuthenticationService service() {
        return new AuthenticationService(cpfValidator, repository, tokenService, limiter);
    }

    private Customer customer(boolean active, String profile) {
        return new Customer(UUID.randomUUID(), "Cliente Teste", active, profile);
    }

    @Test
    void shouldAuthenticateActiveCustomerAndEmitClienteGroup() {
        Customer customer = customer(true, "cliente");
        when(repository.findByCpf(CPF)).thenReturn(Optional.of(customer));

        var result = service().authenticate("529.982.247-25", "10.0.0.1");

        assertEquals("jwt-token", result.accessToken());
        assertEquals(900L, result.expiresIn());

        ArgumentCaptor<TokenSubject> subject = ArgumentCaptor.forClass(TokenSubject.class);
        verify(tokenService).generate(subject.capture());
        assertEquals(customer.id().toString(), subject.getValue().subject());
        assertEquals("Cliente Teste", subject.getValue().name());
        assertEquals(List.of("cliente"), subject.getValue().groups());

        AttemptScope scope = AttemptScope.cpf(CPF, "10.0.0.1");
        verify(limiter).assertNotBlocked(scope);
        verify(limiter).recordSuccess(scope);
        verify(limiter, never()).recordFailure(any());
    }

    @Test
    void shouldReturnGenericErrorAndCountAttemptForUnknownCustomer() {
        when(repository.findByCpf(CPF)).thenReturn(Optional.empty());

        assertThrows(AuthenticationFailedException.class,
                () -> service().authenticate(CPF, "10.0.0.1"));

        verify(limiter).recordFailure(AttemptScope.cpf(CPF, "10.0.0.1"));
        verify(limiter, never()).recordSuccess(any());
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldReturnGenericErrorAndCountAttemptForInactiveCustomer() {
        when(repository.findByCpf(CPF)).thenReturn(Optional.of(customer(false, "cliente")));

        assertThrows(AuthenticationFailedException.class,
                () -> service().authenticate(CPF, "10.0.0.1"));

        verify(limiter).recordFailure(AttemptScope.cpf(CPF, "10.0.0.1"));
    }

    @Test
    void shouldRefuseMissingProfile() {
        when(repository.findByCpf(CPF)).thenReturn(Optional.of(customer(true, null)));

        assertThrows(AuthenticationFailedException.class, () -> service().authenticate(CPF, null));
    }

    @Test
    void shouldNeverIssueTokenForProfileOtherThanCliente() {
        when(repository.findByCpf(CPF)).thenReturn(Optional.of(customer(true, "administrador")));

        assertThrows(AuthenticationFailedException.class, () -> service().authenticate(CPF, null));
        verifyNoInteractions(tokenService);
    }

    @Test
    void shouldNotCountFormatErrors() {
        assertThrows(InvalidCpfException.class, () -> service().authenticate(null, "10.0.0.1"));
        assertThrows(InvalidCpfException.class, () -> service().authenticate("123", "10.0.0.1"));

        verifyNoInteractions(limiter, repository);
    }

    @Test
    void shouldRefuseBlockedCpfWithoutQueryingRegistry() {
        doThrow(new TooManyAttemptsException(900)).when(limiter).assertNotBlocked(any());

        assertThrows(TooManyAttemptsException.class, () -> service().authenticate(CPF, "10.0.0.1"));

        verifyNoInteractions(repository, tokenService);
    }
}
