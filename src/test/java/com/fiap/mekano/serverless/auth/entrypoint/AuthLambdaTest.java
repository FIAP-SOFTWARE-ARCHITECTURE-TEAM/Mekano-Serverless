package com.fiap.mekano.serverless.auth.entrypoint;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.application.AuthenticationService;
import com.fiap.mekano.serverless.auth.domain.AuthenticationResult;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthLambdaTest {

    @Test
    void shouldReturnToken() throws Exception {
        AuthenticationService service =
                mock(AuthenticationService.class);

        when(service.authenticate("52998224725"))
                .thenReturn(
                        new AuthenticationResult(
                                "fake.jwt.token",
                                900
                        )
                );

        AuthLambda lambda = new AuthLambda(
                service,
                new ObjectMapper()
        );

        Map<String, Object> event = Map.of(
                "body",
                "{\"cpf\":\"52998224725\"}",
                "isBase64Encoded",
                false
        );

        Map<String, Object> response =
                lambda.handleRequest(event, null);

        assertEquals(200, response.get("statusCode"));

        String body = response.get("body").toString();

        assertTrue(body.contains("fake.jwt.token"));
        assertTrue(body.contains("\"token_type\":\"Bearer\""));
    }
}
