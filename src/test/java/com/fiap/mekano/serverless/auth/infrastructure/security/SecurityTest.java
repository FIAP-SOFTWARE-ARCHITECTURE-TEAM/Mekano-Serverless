package com.fiap.mekano.serverless.auth.infrastructure.security;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityTest {

    private final BcryptPasswordVerifier verifier = new BcryptPasswordVerifier();

    @Test
    void bcryptAcceptsCorrectPasswordAndRejectsWrongOne() {
        String hash = BCrypt.withDefaults().hashToString(6, "senha-correta".toCharArray());

        assertTrue(verifier.matches("senha-correta", hash));
        assertFalse(verifier.matches("senha-errada", hash));
    }

    @Test
    void bcryptRejectsMissingOrMalformedHashWithoutThrowing() {
        assertFalse(verifier.matches("x", null));
        assertFalse(verifier.matches("x", " "));
        assertFalse(verifier.matches("x", "texto-em-claro"));
    }

    @Test
    void spendVerificationTimeNeverThrows() {
        assertDoesNotThrow(() -> verifier.spendVerificationTime("qualquer"));
    }

    @Test
    void hmacMatchesHmacSha256OfTheSecretFromSecretsManager() throws Exception {
        SecretReader reader = mock(SecretReader.class);
        when(reader.find("mekano/hmac")).thenReturn(Optional.of("chave-hmac"));
        var hasher = new HmacAttemptKeyHasher(reader, Optional.of("mekano/hmac"));

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("chave-hmac".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = HexFormat.of().formatHex(mac.doFinal("52998224725".getBytes(StandardCharsets.UTF_8)));

        assertEquals(expected, hasher.hash("52998224725"));
        assertNotEquals("52998224725", hasher.hash("52998224725"));
        assertEquals(64, hasher.hash("x").length());
    }

    @Test
    void hmacFailsClosedWithoutSecret() {
        SecretReader reader = mock(SecretReader.class);

        assertThrows(IllegalStateException.class,
                () -> new HmacAttemptKeyHasher(reader, Optional.empty()).hash("x"));
        assertThrows(IllegalStateException.class,
                () -> new HmacAttemptKeyHasher(reader, Optional.of(" ")).hash("x"));

        when(reader.find("mekano/hmac")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,
                () -> new HmacAttemptKeyHasher(reader, Optional.of("mekano/hmac")).hash("x"));

        when(reader.find("mekano/hmac")).thenReturn(Optional.of(" "));
        assertThrows(IllegalStateException.class,
                () -> new HmacAttemptKeyHasher(reader, Optional.of("mekano/hmac")).hash("x"));
    }
}
