package com.fiap.mekano.serverless.auth.entrypoint;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.application.AuthenticationService;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import com.fiap.mekano.serverless.auth.domain.exception.AuthenticationFailedException;
import com.fiap.mekano.serverless.auth.domain.exception.InvalidCpfException;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jboss.logging.Logger;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@Named("auth")
public class AuthLambda implements RequestHandler<Map<String, Object>, Map<String, Object>> {

    private static final Logger LOG = Logger.getLogger(AuthLambda.class);

    private final AuthenticationService authenticationService;
    private final ObjectMapper objectMapper;

    @Inject
    public AuthLambda(
            AuthenticationService authenticationService,
            ObjectMapper objectMapper
    ) {
        this.authenticationService = authenticationService;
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

        try {
            AuthRequest request = parseRequest(event);

            AuthenticationResult result =
                    authenticationService.authenticate(request.cpf());

            return response(
                    200,
                    Map.of(
                            "access_token", result.accessToken(),
                            "token_type", "Bearer",
                            "expires_in", result.expiresIn()
                    )
            );

        } catch (InvalidCpfException exception) {
            return response(
                    400,
                    Map.of(
                            "error", exception.getMessage(),
                            "request_id", requestId
                    )
            );

        } catch (AuthenticationFailedException exception) {
            return response(
                    401,
                    Map.of(
                            "error", "AUTHENTICATION_FAILED",
                            "request_id", requestId
                    )
            );

        } catch (JsonProcessingException exception) {
            return response(
                    400,
                    Map.of(
                            "error", "INVALID_JSON",
                            "request_id", requestId
                    )
            );

        } catch (Exception exception) {
            // Nunca logar CPF, JWT, senha ou chave privada.
            LOG.errorf(
                    exception,
                    "Unexpected authentication error. requestId=%s",
                    requestId
            );

            return response(
                    500,
                    Map.of(
                            "error", "INTERNAL_ERROR",
                            "request_id", requestId
                    )
            );
        }
    }

    private AuthRequest parseRequest(
            Map<String, Object> event
    ) throws JsonProcessingException {

        Object rawBody = event == null ? null : event.get("body");

        if (rawBody == null) {
            return new AuthRequest(null);
        }

        if (rawBody instanceof Map<?, ?> bodyMap) {
            Object cpf = bodyMap.get("cpf");
            return new AuthRequest(cpf == null ? null : cpf.toString());
        }

        String body = rawBody.toString();

        if (Boolean.TRUE.equals(event.get("isBase64Encoded"))) {
            body = new String(
                    Base64.getDecoder().decode(body),
                    StandardCharsets.UTF_8
            );
        }

        return objectMapper.readValue(body, AuthRequest.class);
    }

    private Map<String, Object> response(
            int statusCode,
            Object payload
    ) {
        try {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("statusCode", statusCode);
            response.put(
                    "headers",
                    Map.of(
                            "content-type",
                            "application/json; charset=utf-8",
                            "cache-control",
                            "no-store"
                    )
            );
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
