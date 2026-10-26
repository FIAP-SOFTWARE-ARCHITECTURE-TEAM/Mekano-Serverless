package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.SecretProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class JdbcCustomerRepository implements CustomerRepository {

    private static final String SQL = """
            SELECT
                customer_id,
                cpf,
                display_name,
                status,
                roles
            FROM auth_customer_view
            WHERE cpf = ?
            LIMIT 1
            """;

    private final SecretProvider secretProvider;
    private final ObjectMapper objectMapper;
    private final String dbSecretArn;
    private final String hostOverride;

    private volatile DatabaseSecret cachedDatabaseSecret;

    @Inject
    public JdbcCustomerRepository(
            SecretProvider secretProvider,
            ObjectMapper objectMapper,
            @ConfigProperty(name = "mekano.auth.db-secret-arn") String dbSecretArn,
            @ConfigProperty(name = "mekano.auth.db-host-override") String hostOverride
    ) {
        this.secretProvider = secretProvider;
        this.objectMapper = objectMapper;
        this.dbSecretArn = dbSecretArn;
        this.hostOverride = hostOverride;
    }

    @Override
    public Optional<Customer> findByCpf(String cpf) {
        DatabaseSecret database = databaseSecret();

        String host = hostOverride == null || hostOverride.isBlank()
                ? database.host()
                : hostOverride;

        String url = "jdbc:postgresql://%s:%d/%s".formatted(
                host,
                database.resolvedPort(),
                database.resolvedDatabase()
        );

        try (
                Connection connection = DriverManager.getConnection(
                        url,
                        database.username(),
                        database.password()
                );
                PreparedStatement statement = connection.prepareStatement(SQL)
        ) {
            statement.setString(1, cpf);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }

                return Optional.of(mapCustomer(resultSet));
            }

        } catch (SQLException exception) {
            throw new IllegalStateException("Falha ao consultar cliente", exception);
        }
    }

    private Customer mapCustomer(ResultSet resultSet) throws SQLException {
        return new Customer(
                resultSet.getObject("customer_id", UUID.class),
                resultSet.getString("cpf"),
                resultSet.getString("display_name"),
                resultSet.getString("status"),
                extractRoles(resultSet.getArray("roles"))
        );
    }

    private List<String> extractRoles(Array sqlArray) throws SQLException {
        if (sqlArray == null) {
            return List.of("cliente");
        }

        Object value = sqlArray.getArray();

        if (value instanceof String[] roles) {
            return Arrays.asList(roles);
        }

        if (value instanceof Object[] roles) {
            return Arrays.stream(roles)
                    .map(String::valueOf)
                    .toList();
        }

        return List.of("cliente");
    }

    private DatabaseSecret databaseSecret() {
        DatabaseSecret current = cachedDatabaseSecret;

        if (current != null) {
            return current;
        }

        synchronized (this) {
            if (cachedDatabaseSecret == null) {
                cachedDatabaseSecret = parseDatabaseSecret(
                        secretProvider.getSecret(dbSecretArn)
                );
            }
            return cachedDatabaseSecret;
        }
    }

    private DatabaseSecret parseDatabaseSecret(String secretJson) {
        try {
            DatabaseSecret database = objectMapper.readValue(
                    secretJson,
                    DatabaseSecret.class
            );

            if (database.host() == null
                    || database.resolvedDatabase() == null
                    || database.username() == null
                    || database.password() == null) {
                throw new IllegalStateException(
                        "Secret do banco não contém host/database/username/password"
                );
            }

            return database;

        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Secret do banco não contém JSON válido",
                    exception
            );
        }
    }
}
