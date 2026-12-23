package com.fiap.mekano.serverless.auth.infrastructure.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import com.fiap.mekano.serverless.auth.support.MutableClock;
import com.fiap.mekano.serverless.auth.support.TestKeys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Contrato do token (RN-062-1, RN-063-1; SECURITY §1.1 e §1.2). */
class Ed25519JwtTokenServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");

    private final KeyPair keyPair = TestKeys.generate();
    private final SecretReader secrets = mock(SecretReader.class);

    private Ed25519JwtTokenService service(Optional<String> secretId, Optional<String> base64) {
        return new Ed25519JwtTokenService(
                MAPPER, secrets, new MutableClock(NOW), secretId, base64,
                "mekano-api", "mekano-api", 900, "mekano-ed25519-01");
    }

    private Ed25519JwtTokenService service() {
        return service(Optional.empty(), Optional.of(TestKeys.pemBase64(keyPair)));
    }

    private JsonNode part(String jwt, int index) throws Exception {
        return MAPPER.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[index]));
    }

    private void assertSignatureValid(String jwt) throws Exception {
        String[] parts = jwt.split("\\.");
        assertEquals(3, parts.length);

        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(keyPair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
    }

    @Test
    void customerTokenHasTheContractedClaims() throws Exception {
        UUID id = UUID.randomUUID();

        String jwt = service().generate(new TokenSubject(id.toString(), "Cliente Teste", List.of("cliente")));

        assertSignatureValid(jwt);

        JsonNode header = part(jwt, 0);
        assertEquals("EdDSA", header.get("alg").asText());
        assertEquals("JWT", header.get("typ").asText());
        assertEquals("mekano-ed25519-01", header.get("kid").asText());

        JsonNode claims = part(jwt, 1);
        assertEquals("mekano-api", claims.get("iss").asText());
        assertEquals("mekano-api", claims.get("aud").asText());
        assertEquals(id.toString(), claims.get("sub").asText());
        assertEquals("Cliente Teste", claims.get("name").asText());
        assertEquals(1, claims.get("groups").size());
        assertEquals("cliente", claims.get("groups").get(0).asText());
        assertEquals(UUID.fromString(claims.get("jti").asText()).toString(), claims.get("jti").asText());
        assertEquals(NOW.getEpochSecond(), claims.get("iat").asLong());
        assertEquals(NOW.getEpochSecond(), claims.get("nbf").asLong());
        assertEquals(NOW.getEpochSecond() + 900, claims.get("exp").asLong());

        // claims que não devem existir (SECURITY §1.1)
        assertFalse(claims.has("clienteUuid"));
        assertFalse(claims.has("cpf"));
        assertFalse(claims.has("role"));
    }

    @Test
    void teamTokenCarriesProfileWithSameKeyAndIssuer() throws Exception {
        String jwt = service().generate(
                new TokenSubject(UUID.randomUUID().toString(), "Maria", List.of("mecanico")));

        assertSignatureValid(jwt);
        assertEquals("mekano-api", part(jwt, 1).get("iss").asText());
        assertEquals("mecanico", part(jwt, 1).get("groups").get(0).asText());
        assertEquals("Maria", part(jwt, 1).get("name").asText());
    }

    @Test
    void serviceTokenHasServiceProfileAndNoName() throws Exception {
        String jwt = service().generate(
                new TokenSubject("service:execution", null, List.of("service:execution")));

        assertSignatureValid(jwt);
        JsonNode claims = part(jwt, 1);
        assertEquals("service:execution", claims.get("sub").asText());
        assertEquals("service:execution", claims.get("groups").get(0).asText());
        assertFalse(claims.has("name"));
        assertEquals(900, service().expiresInSeconds());
    }

    @Test
    void shouldHonorShortValidityOfTheInternalToken() throws Exception {
        String jwt = service().generate(new TokenSubject("service:auth", null, List.of("service:auth")), 60);

        assertSignatureValid(jwt);
        assertEquals(NOW.getEpochSecond() + 60, part(jwt, 1).get("exp").asLong());
        assertEquals("service:auth", part(jwt, 1).get("groups").get(0).asText());
    }

    @Test
    void shouldGenerateUniqueJti() throws Exception {
        var subject = new TokenSubject("a", "b", List.of("cliente"));
        var service = service();

        assertFalse(part(service.generate(subject), 1).get("jti").asText()
                .equals(part(service.generate(subject), 1).get("jti").asText()));
    }

    @Test
    void shouldReadPrivateKeyFromSecretsManagerAsRawPemOrBase64() throws Exception {
        when(secrets.find("mekano/jwt")).thenReturn(Optional.of(TestKeys.pem(keyPair)));

        String jwt = service(Optional.of("mekano/jwt"), Optional.empty())
                .generate(new TokenSubject("a", "b", List.of("cliente")));
        assertSignatureValid(jwt);

        when(secrets.find("mekano/jwt64")).thenReturn(Optional.of(TestKeys.pemBase64(keyPair)));
        assertSignatureValid(service(Optional.of("mekano/jwt64"), Optional.empty())
                .generate(new TokenSubject("a", "b", List.of("cliente"))));
    }

    @Test
    void shouldPreferSecretsManagerOverEnvironmentKeyAndCacheTheKey() throws Exception {
        when(secrets.find("mekano/jwt")).thenReturn(Optional.of(TestKeys.pem(keyPair)));
        var service = service(Optional.of("mekano/jwt"), Optional.of("ignored"));

        service.generate(new TokenSubject("a", "b", List.of("cliente")));
        service.generate(new TokenSubject("a", "b", List.of("cliente")));

        org.mockito.Mockito.verify(secrets, org.mockito.Mockito.times(1)).find("mekano/jwt");
    }

    @Test
    void shouldFailWhenKeyIsMissingOrInvalidWithoutLeakingIt() {
        var subject = new TokenSubject("a", "b", List.of("cliente"));

        assertThrows(IllegalStateException.class,
                () -> service(Optional.empty(), Optional.empty()).generate(subject));
        assertThrows(IllegalStateException.class,
                () -> service(Optional.empty(), Optional.of("  ")).generate(subject));
        verifyNoInteractions(secrets);

        when(secrets.find("mekano/jwt")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,
                () -> service(Optional.of("mekano/jwt"), Optional.empty()).generate(subject));

        var invalid = assertThrows(IllegalStateException.class,
                () -> service(Optional.empty(), Optional.of("bm90LWEta2V5")).generate(subject));
        assertFalse(String.valueOf(invalid.getCause()).contains("bm90LWEta2V5"));
    }
}
