package com.fiap.mekano.serverless.auth.infrastructure.database;

public record DatabaseSecret(
        String host,
        Integer port,
        String dbname,
        String database,
        String username,
        String password
) {
    public String resolvedDatabase() {
        if (dbname != null && !dbname.isBlank()) {
            return dbname;
        }
        return database;
    }

    public int resolvedPort() {
        return port == null ? 5432 : port;
    }
}
