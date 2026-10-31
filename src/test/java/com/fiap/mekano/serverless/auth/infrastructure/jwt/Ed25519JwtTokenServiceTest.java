
package com.fiap.mekano.serverless.auth.infrastructure.jwt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Ed25519JwtTokenServiceTest {

    @Test
    void shouldGenerateValidEd25519Jwt() throws Exception {
        var keyPair = KeyPairGenerator
                .getInstance("Ed25519")
                .generateKeyPair();

        String privatePem = """
                -----BEGIN PRIVATE KEY-----
                %s
                -----END PRIVATE KEY-----
                """.formatted(
                Base64.getMimeEncoder(
                                64,
                                "\n".getBytes(StandardCharsets.US_ASCII)
                        )
                        .encodeToString(keyPair.getPrivate().getEncoded())
        );

        String privateKeyBase64 = Base64.getEncoder()
                .encodeToString(privatePem.getBytes(StandardCharsets.UTF_8));

        Ed25519JwtTokenService service =
                new Ed25519JwtTokenService(
                        new ObjectMapper(),
                        privateKeyBase64,
                        "mekano-api",
                        "mekano-api",
                        900,
                        "key-01"
                );

        Customer customer = new Customer(
                UUID.randomUUID(),
                "52998224725",
                "Cliente Teste",
                "ATIVO",
                List.of("cliente")
        );

        String jwt = service.generate(customer);

        String[] parts = jwt.split("\\.");
        assertEquals(3, parts.length);

        String signingInput = parts[0] + "." + parts[1];

        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(keyPair.getPublic());
        verifier.update(signingInput.getBytes(StandardCharsets.US_ASCII));

        assertTrue(
                verifier.verify(
                        Base64.getUrlDecoder().decode(parts[2])
                )
        );

        String header = new String(
                Base64.getUrlDecoder().decode(parts[0]),
                StandardCharsets.UTF_8
        );

        assertTrue(header.contains("\"alg\":\"EdDSA\""));
    }
}
