package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RegistryRepositoriesTest {

    private final RegistryConnectionFactory connections = mock(RegistryConnectionFactory.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final ResultSet resultSet = mock(ResultSet.class);

    private void wire(String sql) throws SQLException {
        when(connections.open()).thenReturn(connection);
        when(connection.prepareStatement(sql)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
    }

    @Test
    void customerQueryReadsOnlyLoginColumnsFromClientes() {
        String sql = JdbcCustomerRepository.SQL.toLowerCase();

        assertTrue(sql.contains("from clientes"));
        for (String forbidden : List.of("telefone", "email", "endereco", "select *")) {
            assertFalse(sql.contains(forbidden), forbidden);
        }
        for (String column : List.of("uuid", "cpf", "nome", "is_active", "deleted_at", "perfis")) {
            assertTrue(sql.contains(column), column);
        }
    }

    @Test
    void teamQueryReadsOnlyLoginColumnsOfActiveUsers() {
        String sql = JdbcTeamUserRepository.SQL.toLowerCase();

        assertTrue(sql.contains("from usuarios_equipe"));
        assertTrue(sql.contains("is_active"));
        assertTrue(sql.contains("deleted_at is null"));
        assertFalse(sql.contains("select *"));
    }

    @Test
    void mapsCustomerRow() throws SQLException {
        wire(JdbcCustomerRepository.SQL);
        UUID id = UUID.randomUUID();
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getObject("uuid", UUID.class)).thenReturn(id);
        when(resultSet.getString("cpf")).thenReturn("52998224725");
        when(resultSet.getString("nome")).thenReturn("Cliente");
        when(resultSet.getString("status")).thenReturn("ATIVO");
        when(resultSet.getString("perfis")).thenReturn(" cliente ");

        Optional<Customer> customer = new JdbcCustomerRepository(connections).findByCpf("52998224725");

        assertEquals(id, customer.orElseThrow().id());
        assertEquals("Cliente", customer.get().name());
        assertEquals("ATIVO", customer.get().status());
        assertEquals(List.of("cliente"), customer.get().roles());
        verify(statement).setString(1, "52998224725");
    }

    @Test
    void customerWithoutProfileHasNoRoles() throws SQLException {
        wire(JdbcCustomerRepository.SQL);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getString("perfis")).thenReturn(null);

        assertTrue(new JdbcCustomerRepository(connections).findByCpf("1").orElseThrow().roles().isEmpty());
    }

    @Test
    void unknownCustomerIsEmptyAndSqlErrorIsWrapped() throws SQLException {
        wire(JdbcCustomerRepository.SQL);
        when(resultSet.next()).thenReturn(false);

        var repository = new JdbcCustomerRepository(connections);
        assertTrue(repository.findByCpf("1").isEmpty());

        when(connections.open()).thenThrow(new SQLException("down"));
        assertThrows(IllegalStateException.class, () -> repository.findByCpf("1"));
    }

    @Test
    void mapsTeamUserRow() throws SQLException {
        wire(JdbcTeamUserRepository.SQL);
        UUID id = UUID.randomUUID();
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getObject("uuid", UUID.class)).thenReturn(id);
        when(resultSet.getString("usuario")).thenReturn("maria");
        when(resultSet.getString("nome")).thenReturn("Maria");
        when(resultSet.getString("senha_hash")).thenReturn("$2a$hash");
        when(resultSet.getString("perfil")).thenReturn("mecanico");

        TeamUser user = new JdbcTeamUserRepository(connections).findActiveByUsername("maria").orElseThrow();

        assertEquals(new TeamUser(id, "maria", "Maria", "$2a$hash", "mecanico"), user);
        verify(statement).setString(1, "maria");
    }

    @Test
    void unknownTeamUserIsEmptyAndSqlErrorIsWrapped() throws SQLException {
        wire(JdbcTeamUserRepository.SQL);
        when(resultSet.next()).thenReturn(false);

        var repository = new JdbcTeamUserRepository(connections);
        assertTrue(repository.findActiveByUsername("x").isEmpty());

        when(connections.open()).thenThrow(new SQLException("down"));
        assertThrows(IllegalStateException.class, () -> repository.findActiveByUsername("x"));
    }

    // --- RegistryConnectionFactory: configuração e credencial (RN-062-4) ---

    private RegistryConnectionFactory factory(SecretReader reader, String host, String secretId,
                                              String user, String password) {
        return new RegistryConnectionFactory(
                reader, new ObjectMapper(), Optional.ofNullable(host), 5432, Optional.of("registry"),
                "require", Optional.ofNullable(secretId), Optional.ofNullable(user), Optional.ofNullable(password));
    }

    @Test
    void connectionFailsWithoutHost() {
        var factory = factory(mock(SecretReader.class), null, null, "u", "p");

        assertThrows(IllegalStateException.class, factory::open);
    }

    @Test
    void connectionFailsWithoutAnyCredential() {
        var factory = factory(mock(SecretReader.class), "localhost", null, null, null);

        assertThrows(IllegalStateException.class, factory::open);
        assertThrows(IllegalStateException.class,
                () -> factory(mock(SecretReader.class), "localhost", " ", "u", " ").open());
    }

    @Test
    void credentialFromSecretsManagerMustBeValidJsonWithoutLeakingContent() {
        SecretReader reader = mock(SecretReader.class);
        when(reader.find("mekano/db")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () -> factory(reader, "localhost", "mekano/db", null, null).open());

        when(reader.find("mekano/db")).thenReturn(Optional.of("não-é-json-SEGREDO"));
        var invalid = assertThrows(IllegalStateException.class,
                () -> factory(reader, "localhost", "mekano/db", null, null).open());
        assertFalse(invalid.getMessage().contains("SEGREDO"));

        when(reader.find("mekano/db")).thenReturn(Optional.of("{\"username\":\"ro\"}"));
        assertThrows(IllegalStateException.class, () -> factory(reader, "localhost", "mekano/db", null, null).open());
    }

    @Test
    void validSecretCredentialReachesJdbcLayer() {
        SecretReader reader = mock(SecretReader.class);
        when(reader.find("mekano/db")).thenReturn(Optional.of("{\"username\":\"ro\",\"password\":\"pw\"}"));

        // host inalcançável: prova que a credencial foi aceita e o erro vem do driver JDBC
        var factory = new RegistryConnectionFactory(reader, new ObjectMapper(), Optional.of("127.0.0.1"), 1,
                Optional.of("registry"), "require", Optional.of("mekano/db"), Optional.empty(), Optional.empty());

        assertThrows(SQLException.class, factory::open);
        verify(reader).find(anyString());
    }
}
