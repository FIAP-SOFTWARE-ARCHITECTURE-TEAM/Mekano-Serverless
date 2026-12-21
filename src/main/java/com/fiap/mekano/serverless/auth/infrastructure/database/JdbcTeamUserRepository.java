package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

/**
 * Leitura direta de {@code usuarios_equipe} (RN-063-2; tabela proposta,
 * DATA_MODEL §2.3.5) só nas colunas de login, com a mesma credencial somente
 * leitura do cliente (exceção da ADR-012 estendida na CR-008).
 */
@ApplicationScoped
public class JdbcTeamUserRepository implements TeamUserRepository {

    static final String SQL = """
            SELECT
                uuid,
                usuario,
                nome,
                senha_hash,
                perfil
            FROM usuarios_equipe
            WHERE usuario = ?
              AND is_active
              AND deleted_at IS NULL
            LIMIT 1
            """;

    private final RegistryConnectionFactory connections;

    @Inject
    public JdbcTeamUserRepository(RegistryConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    public Optional<TeamUser> findActiveByUsername(String username) {
        try (
                Connection connection = connections.open();
                PreparedStatement statement = connection.prepareStatement(SQL)
        ) {
            statement.setString(1, username);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }

                return Optional.of(new TeamUser(
                        resultSet.getObject("uuid", UUID.class),
                        resultSet.getString("usuario"),
                        resultSet.getString("nome"),
                        resultSet.getString("senha_hash"),
                        resultSet.getString("perfil")
                ));
            }

        } catch (SQLException exception) {
            throw new IllegalStateException("Falha ao consultar usuário da equipe", exception);
        }
    }
}
