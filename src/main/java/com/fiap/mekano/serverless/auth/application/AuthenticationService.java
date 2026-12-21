package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AttemptScope;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Login do cliente por CPF (RN-062) com limite de tentativas (RN-064-4). */
@ApplicationScoped
public class AuthenticationService {

    /** Perfil único e não editável do cliente (RN-062, CR-008). */
    static final List<String> CUSTOMER_GROUPS = List.of("cliente");

    private final CpfValidator cpfValidator;
    private final CustomerRepository customerRepository;
    private final TokenService tokenService;
    private final LoginAttemptLimiter limiter;
    private final Set<String> activeStatuses;

    @Inject
    public AuthenticationService(
            CpfValidator cpfValidator,
            CustomerRepository customerRepository,
            TokenService tokenService,
            LoginAttemptLimiter limiter,
            @ConfigProperty(name = "mekano.auth.active-statuses") String activeStatuses
    ) {
        this.cpfValidator = cpfValidator;
        this.customerRepository = customerRepository;
        this.tokenService = tokenService;
        this.limiter = limiter;
        this.activeStatuses = parseStatuses(activeStatuses);
    }

    public AuthenticationResult authenticate(String rawCpf, String origin) {
        // Erro de formato (400) sai aqui e não conta como tentativa.
        String cpf = cpfValidator.validate(rawCpf);
        AttemptScope scope = AttemptScope.cpf(cpf, origin);

        limiter.assertNotBlocked(scope);

        Customer customer;
        try {
            customer = findActiveCustomer(cpf);
        } catch (AuthenticationFailedException exception) {
            limiter.recordFailure(scope);
            throw exception;
        }

        limiter.recordSuccess(scope);

        String token = tokenService.generate(new TokenSubject(
                customer.id().toString(),
                customer.name(),
                CUSTOMER_GROUPS
        ));

        return new AuthenticationResult(token, tokenService.expiresInSeconds());
    }

    private Customer findActiveCustomer(String cpf) {
        // CPF inexistente, cliente inativo e perfil inesperado: mesma recusa.
        Customer customer = customerRepository.findByCpf(cpf)
                .orElseThrow(AuthenticationFailedException::new);

        String normalizedStatus = customer.status() == null
                ? ""
                : customer.status().trim().toUpperCase(Locale.ROOT);

        if (!activeStatuses.contains(normalizedStatus)) {
            throw new AuthenticationFailedException();
        }

        // O Registry só admite "cliente" (CHECK); qualquer outro valor nunca vira token.
        if (!CUSTOMER_GROUPS.equals(customer.roles())) {
            throw new AuthenticationFailedException();
        }

        return customer;
    }

    private Set<String> parseStatuses(String statuses) {
        return Arrays.stream(statuses.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
