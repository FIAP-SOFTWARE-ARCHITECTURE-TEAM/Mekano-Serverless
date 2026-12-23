package com.fiap.mekano.serverless.auth.entrypoint;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.application.AuthenticationService;
import com.fiap.mekano.serverless.auth.application.ServiceAuthenticationService;
import com.fiap.mekano.serverless.auth.application.TeamAuthenticationService;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidRequestException;
import com.fiap.mekano.serverless.auth.domain.exception.RegistryUnavailableException;
import com.fiap.mekano.serverless.auth.domain.exception.TooManyAttemptsException;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jboss.logging.Logger;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Função de login (RN-062, RN-063, RN-064). Rotas (API_CONTRACTS §10):
 * {@code POST /auth/token} (cliente), {@code POST /auth/token/equipe} e
 * {@code POST /auth/token/servico} (propostas). Sem caminho no evento, vale o
 * login do cliente (invocação direta).
 */
@Named("auth")
public class AuthLambda implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final Logger LOG = Logger.getLogger(AuthLambda.class);

    private enum Route { CLIENTE, EQUIPE, SERVICO }

    private final AuthenticationService customerService;
    private final TeamAuthenticationService teamService;
    private final ServiceAuthenticationService serviceService;
    private final ObjectMapper objectMapper;

    @Inject
    public AuthLambda(
            AuthenticationService customerService,
            TeamAuthenticationService teamService,
            ServiceAuthenticationService serviceService,
            ObjectMapper objectMapper
    ) {
        this.customerService = customerService;
        this.teamService = teamService;
        this.serviceService = serviceService;
        this.objectMapper = objectMapper;
    }

    @Override
    public Map<String, Object> handleRequest(
            Map<String, Object> event,
            Context context
    ) {
        String requestId = context == null
                ? "local"
                : context.getAwsRequestId();

        Route route = route(event);

        try {
            JsonNode body = parseBody(event);
            String origin = origin(event);

            AuthenticationResult result = switch (route) {
                case CLIENTE -> customerService.authenticate(text(body, "cpf"), origin);
                case EQUIPE -> teamService.authenticate(
                        text(body, "usuario"), text(body, "senha"), origin);
                case SERVICO -> serviceService.authenticate(
                        text(body, "identificador"), text(body, "segredo"), origin);
            };

            return response(
                    200,
                    Map.of(),
                    Map.of(
                            "access_token", result.accessToken(),
                            "token_type", "Bearer",
                            "expires_in", result.expiresIn()
                    )
            );

        } catch (InvalidRequestException exception) {
            return error(400, exception.getMessage(), requestId);

        } catch (AuthenticationFailedException exception) {
            return error(401, "AUTHENTICATION_FAILED", requestId);

        } catch (TooManyAttemptsException exception) {
            // Só rota e segundos: nunca CPF, usuário, origem nem hash.
            LOG.warnf("LOGIN_BLOCKED route=%s requestId=%s", route, requestId);

            return response(
                    429,
                    Map.of("retry-after", Long.toString(exception.retryAfterSeconds())),
                    Map.of(
                            "error", "TOO_MANY_ATTEMPTS",
                            "retry_after_seconds", exception.retryAfterSeconds(),
                            "request_id", requestId
                    )
            );

        } catch (RegistryUnavailableException exception) {
            // A mensagem é só o status ou o tipo do erro (sem dado pessoal).
            LOG.errorf("Registry unavailable. route=%s requestId=%s reason=%s",
                    route, requestId, exception.getMessage());
            return error(503, "SERVICE_UNAVAILABLE", requestId);

        } catch (JsonProcessingException exception) {
            return error(400, "INVALID_JSON", requestId);

        } catch (Exception exception) {
            // Nunca logar CPF, usuário, senha, segredo, JWT ou chave privada, nem
            // mensagem/stack da exceção (pode trazer dado sensível).
            // Só a classe e o requestId, para correlação.
            LOG.errorf(
                    "Unexpected authentication error. route=%s requestId=%s exception=%s",
                    route,
                    requestId,
                    exception.getClass().getName()
            );

            return error(500, "INTERNAL_ERROR", requestId);
        }
    }

    private Route route(Map<String, Object> event) {
        String path = path(event);

        if (path.endsWith("/auth/token/equipe")) {
            return Route.EQUIPE;
        }
        if (path.endsWith("/auth/token/servico")) {
            return Route.SERVICO;
        }
        return Route.CLIENTE;
    }

    private String path(Map<String, Object> event) {
        if (event == null) {
            return "";
        }

        Object rawPath = event.get("rawPath");
        if (rawPath instanceof String value) {
            return value;
        }

        Object path = event.get("path");
        if (path instanceof String value) {
            return value;
        }

        Object http = nested(event, "requestContext", "http");
        if (http instanceof Map<?, ?> map && map.get("path") instanceof String value) {
            return value;
        }

        return "";
    }

    /** IP de origem informado pelo gateway (HTTP API v2 ou REST API v1). */
    private String origin(Map<String, Object> event) {
        if (event == null) {
            return null;
        }

        Object http = nested(event, "requestContext", "http");
        if (http instanceof Map<?, ?> map && map.get("sourceIp") instanceof String value) {
            return value;
        }

        Object identity = nested(event, "requestContext", "identity");
        if (identity instanceof Map<?, ?> map && map.get("sourceIp") instanceof String value) {
            return value;
        }

        return null;
    }

    private Object nested(Map<String, Object> event, String first, String second) {
        if (event.get(first) instanceof Map<?, ?> map) {
            return map.get(second);
        }
        return null;
    }

    private JsonNode parseBody(Map<String, Object> event) throws JsonProcessingException {
        Object rawBody = event == null ? null : event.get("body");

        if (rawBody == null) {
            return objectMapper.createObjectNode();
        }

        if (rawBody instanceof Map<?, ?>) {
            return objectMapper.valueToTree(rawBody);
        }

        String body = rawBody.toString();

        if (Boolean.TRUE.equals(event.get("isBase64Encoded"))) {
            try {
                body = new String(
                        Base64.getDecoder().decode(body),
                        StandardCharsets.UTF_8
                );
            } catch (IllegalArgumentException invalidBase64) {
                throw new InvalidRequestException("INVALID_JSON");
            }
        }

        JsonNode node = objectMapper.readTree(body);

        if (node == null || !node.isObject()) {
            throw new InvalidRequestException("INVALID_JSON");
        }

        return node;
    }

    private String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        return value == null || !value.isValueNode() || value.isNull()
                ? null
                : value.asText();
    }

    private Map<String, Object> error(int statusCode, String code, String requestId) {
        return response(
                statusCode,
                Map.of(),
                Map.of(
                        "error", code,
                        "request_id", requestId
                )
        );
    }

    private Map<String, Object> response(
            int statusCode,
            Map<String, String> extraHeaders,
            Object payload
    ) {
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("content-type", "application/json; charset=utf-8");
            headers.put("cache-control", "no-store");
            headers.putAll(extraHeaders);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("statusCode", statusCode);
            response.put("headers", headers);
            response.put("body", objectMapper.writeValueAsString(payload));
            return response;

        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Falha ao serializar resposta",
                    exception
            );
        }
    }
}
