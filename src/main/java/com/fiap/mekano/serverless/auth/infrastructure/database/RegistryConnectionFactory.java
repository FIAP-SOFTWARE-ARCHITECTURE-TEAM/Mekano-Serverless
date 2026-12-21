package com.fiap.mekano.serverless.auth.infrastructure.database;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Optional;

/**
 * Conexão somente leitura com o banco do Registry (ADR-012, ADR-018).
 * A credencial vem do Secrets Manager (JSON com {@code username} e
 * {@code password}); as variáveis DB_USERNAME e DB_PASSWORD ficam só como
 * alternativa para ambiente local.
 */
@ApplicationScoped
public class RegistryConnectionFactory {

    private final SecretReader secretReader;
    private final ObjectMapper objectMapper;
    private final Optional<String> host;
    private final int port;
    private final Optional<String> database;
    private final String sslMode;
    private final Optional<String> credentialsSecretId;
    private final Optional<String> username;
    private final Optional<String> password;

    @Inject
    public RegistryConnectionFactory(
            SecretReader secretReader,
            ObjectMapper objectMapper,
            @ConfigProperty(name = "mekano.auth.db-host") Optional<String> host,
            @ConfigProperty(name = "mekano.auth.db-port") int port,
            @ConfigProperty(name = "mekano.auth.db-name") Optional<String> database,
            @ConfigProperty(name = "mekano.auth.db-ssl-mode") String sslMode,
            @ConfigProperty(name = "mekano.auth.db-credentials-secret-id") Optional<String> credentialsSecretId,
            @ConfigProperty(name = "mekano.auth.db-username") Optional<String> username,
            @ConfigProperty(name = "mekano.auth.db-password") Optional<String> password
    ) {
        this.secretReader = secretReader;
        this.objectMapper = objectMapper;
        this.host = host;
        this.port = port;
        this.database = database;
        this.sslMode = sslMode;
        this.credentialsSecretId = credentialsSecretId;
        this.username = username;
        this.password = password;
    }

    public Connection open() throws SQLException {
        String hostValue = required(host, "DB_HOST");
        String databaseValue = required(database, "DB_NAME");
        String[] credentials = credentials();

        String url = "jdbc:postgresql://%s:%d/%s?sslmode=%s".formatted(
                hostValue, port, databaseValue, sslMode);

        return DriverManager.getConnection(url, credentials[0], credentials[1]);
    }

    private String[] credentials() {
        if (credentialsSecretId.isPresent() && !credentialsSecretId.get().isBlank()) {
            String json = secretReader.find(credentialsSecretId.get())
                    .orElseThrow(() -> new IllegalStateException("Credencial do banco ausente no Secrets Manager"));
            try {
                JsonNode node = objectMapper.readTree(json);
                return new String[]{
                        requiredText(node, "username"),
                        requiredText(node, "password")
                };
            } catch (IllegalStateException exception) {
                throw exception;
            } catch (Exception exception) {
                // Não anexa a causa: o conteúdo do segredo não pode ir para log.
                throw new IllegalStateException("Credencial do banco inválida no Secrets Manager");
            }
        }

        return new String[]{
                required(username, "DB_USERNAME"),
                required(password, "DB_PASSWORD")
        };
    }

    private static String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalStateException("Credencial do banco sem o campo " + field);
        }
        return value.asText();
    }

    private static String required(Optional<String> value, String name) {
        return value.filter(item -> !item.isBlank())
                .orElseThrow(() -> new IllegalStateException(name + " não configurado"));
    }
}
