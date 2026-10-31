
package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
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

    private final String host;
    private final int port;
    private final String database;
    private final String username;
    private final String password;

    @Inject
    public JdbcCustomerRepository(
            @ConfigProperty(name = "mekano.auth.db-host") String host,
            @ConfigProperty(name = "mekano.auth.db-port") int port,
            @ConfigProperty(name = "mekano.auth.db-name") String database,
            @ConfigProperty(name = "mekano.auth.db-username") String username,
            @ConfigProperty(name = "mekano.auth.db-password") String password
    ) {
        this.host = host;
        this.port = port;
        this.database = database;
        this.username = username;
        this.password = password;
    }

    @Override
    public Optional<Customer> findByCpf(String cpf) {
        validateConfiguration();

        String url = "jdbc:postgresql://%s:%d/%s".formatted(
                host,
                port,
                database
        );

        try (
                Connection connection = DriverManager.getConnection(
                        url,
                        username,
                        password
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

    private void validateConfiguration() {
        if (host == null || host.isBlank()) {
            throw new IllegalStateException("DB_HOST não configurado");
        }

        if (database == null || database.isBlank()) {
            throw new IllegalStateException("DB_NAME não configurado");
        }

        if (username == null || username.isBlank()) {
            throw new IllegalStateException("DB_USERNAME não configurado");
        }

        if (password == null || password.isBlank()) {
            throw new IllegalStateException("DB_PASSWORD não configurado");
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
}
