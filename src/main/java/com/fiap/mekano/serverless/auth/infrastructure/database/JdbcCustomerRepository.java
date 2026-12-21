package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Leitura direta de {@code clientes} no banco do Registry (RN-062-3): só UUID,
 * CPF, nome, status e perfil (DATA_MODEL §2.3.4). A coluna {@code perfis} é
 * proposta (RN-062-7, task do Registry).
 */
@ApplicationScoped
public class JdbcCustomerRepository implements CustomerRepository {

    static final String SQL = """
            SELECT
                uuid,
                cpf,
                nome,
                CASE WHEN is_active AND deleted_at IS NULL THEN 'ATIVO' ELSE 'INATIVO' END AS status,
                perfis
            FROM clientes
            WHERE cpf = ?
            LIMIT 1
            """;

    private final RegistryConnectionFactory connections;

    @Inject
    public JdbcCustomerRepository(RegistryConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    public Optional<Customer> findByCpf(String cpf) {
        try (
                Connection connection = connections.open();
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
        String profile = resultSet.getString("perfis");

        return new Customer(
                resultSet.getObject("uuid", UUID.class),
                resultSet.getString("cpf"),
                resultSet.getString("nome"),
                resultSet.getString("status"),
                profile == null ? List.of() : List.of(profile.trim())
        );
    }
}
