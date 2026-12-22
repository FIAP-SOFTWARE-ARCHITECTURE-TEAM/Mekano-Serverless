package com.fiap.mekano.serverless.auth.infrastructure.security;

import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityTest {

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
