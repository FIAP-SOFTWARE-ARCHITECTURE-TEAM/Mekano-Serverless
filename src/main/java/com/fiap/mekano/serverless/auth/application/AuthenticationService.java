package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@ApplicationScoped
public class AuthenticationService {

    private final CpfValidator cpfValidator;
    private final CustomerRepository customerRepository;
    private final TokenService tokenService;
    private final Set<String> activeStatuses;

    @Inject
    public AuthenticationService(
            CpfValidator cpfValidator,
            CustomerRepository customerRepository,
            TokenService tokenService,
            @ConfigProperty(name = "mekano.auth.active-statuses") String activeStatuses
    ) {
        this.cpfValidator = cpfValidator;
        this.customerRepository = customerRepository;
        this.tokenService = tokenService;
        this.activeStatuses = parseStatuses(activeStatuses);
    }

    public AuthenticationResult authenticate(String rawCpf) {
        String cpf = cpfValidator.validate(rawCpf);

        Customer customer = customerRepository.findByCpf(cpf)
                .orElseThrow(AuthenticationFailedException::new);

        String normalizedStatus = customer.status() == null
                ? ""
                : customer.status().trim().toUpperCase(Locale.ROOT);

        if (!activeStatuses.contains(normalizedStatus)) {
            throw new AuthenticationFailedException();
        }

        String token = tokenService.generate(customer);

        return new AuthenticationResult(
                token,
                tokenService.expiresInSeconds()
        );
    }

    private Set<String> parseStatuses(String statuses) {
        return Arrays.stream(statuses.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(value -> value.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
