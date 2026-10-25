package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthenticationServiceTest {

    private final CpfValidator cpfValidator = new CpfValidator();

    @Test
    void shouldAuthenticateActiveCustomer() {
        CustomerRepository repository = mock(CustomerRepository.class);
        TokenService tokenService = mock(TokenService.class);

        Customer customer = new Customer(
                UUID.randomUUID(),
                "52998224725",
                "Cliente Teste",
                "ATIVO",
                List.of("cliente")
        );

        when(repository.findByCpf("52998224725"))
                .thenReturn(Optional.of(customer));

        when(tokenService.generate(customer))
                .thenReturn("jwt-token");

        when(tokenService.expiresInSeconds())
                .thenReturn(900L);

        AuthenticationService service = new AuthenticationService(
                cpfValidator,
                repository,
                tokenService,
                "ATIVO,ACTIVE"
        );

        var result = service.authenticate("529.982.247-25");

        assertEquals("jwt-token", result.accessToken());
        assertEquals(900L, result.expiresIn());

        verify(repository).findByCpf("52998224725");
    }

    @Test
    void shouldReturnGenericErrorForUnknownCustomer() {
        CustomerRepository repository = mock(CustomerRepository.class);
        TokenService tokenService = mock(TokenService.class);

        when(repository.findByCpf("52998224725"))
                .thenReturn(Optional.empty());

        AuthenticationService service = new AuthenticationService(
                cpfValidator,
                repository,
                tokenService,
                "ATIVO"
        );

        assertThrows(
                AuthenticationFailedException.class,
                () -> service.authenticate("52998224725")
        );
    }

    @Test
    void shouldReturnGenericErrorForInactiveCustomer() {
        CustomerRepository repository = mock(CustomerRepository.class);
        TokenService tokenService = mock(TokenService.class);

        Customer customer = new Customer(
                UUID.randomUUID(),
                "52998224725",
                "Cliente Teste",
                "INATIVO",
                List.of("cliente")
        );

        when(repository.findByCpf("52998224725"))
                .thenReturn(Optional.of(customer));

        AuthenticationService service = new AuthenticationService(
                cpfValidator,
                repository,
                tokenService,
                "ATIVO"
        );

        assertThrows(
                AuthenticationFailedException.class,
                () -> service.authenticate("52998224725")
        );
    }
}
