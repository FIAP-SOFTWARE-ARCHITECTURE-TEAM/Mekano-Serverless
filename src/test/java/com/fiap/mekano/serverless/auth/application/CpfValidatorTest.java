package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.exception.InvalidCpfException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CpfValidatorTest {

    private final CpfValidator validator = new CpfValidator();

    @Test
    void shouldNormalizeAndValidateCpf() {
        assertEquals(
                "52998224725",
                validator.validate("529.982.247-25")
        );
    }

    @Test
    void shouldAcceptValidCpf() {
        assertTrue(validator.isValid("52998224725"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "11111111111",
            "00000000000",
            "123",
            "52998224724"
    })
    void shouldRejectInvalidCpf(String cpf) {
        assertFalse(validator.isValid(cpf));
    }

    @Test
    void shouldThrowForInvalidCpf() {
        InvalidCpfException exception = assertThrows(
                InvalidCpfException.class,
                () -> validator.validate("111.111.111-11")
        );

        assertEquals("CPF_INVALID", exception.getMessage());
    }
}
