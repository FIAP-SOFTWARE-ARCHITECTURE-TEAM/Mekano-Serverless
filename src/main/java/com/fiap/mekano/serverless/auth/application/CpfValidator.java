package com.fiap.mekano.serverless.auth.application;

import com.fiap.mekano.serverless.auth.domain.exception.InvalidCpfException;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class CpfValidator {

    public String validate(String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidCpfException("CPF_REQUIRED");
        }

        String cpf = value.replaceAll("\\D", "");

        if (!isValid(cpf)) {
            throw new InvalidCpfException("CPF_INVALID");
        }

        return cpf;
    }

    public boolean isValid(String cpf) {
        if (cpf == null || !cpf.matches("\\d{11}")) {
            return false;
        }

        if (cpf.chars().distinct().count() == 1) {
            return false;
        }

        int first = calculateDigit(cpf.substring(0, 9), 10);
        if (first != Character.digit(cpf.charAt(9), 10)) {
            return false;
        }

        int second = calculateDigit(cpf.substring(0, 10), 11);
        return second == Character.digit(cpf.charAt(10), 10);
    }

    private int calculateDigit(String base, int weight) {
        int sum = 0;

        for (int i = 0; i < base.length(); i++) {
            int digit = Character.digit(base.charAt(i), 10);
            sum += digit * (weight - i);
        }

        int result = (sum * 10) % 11;
        return result == 10 ? 0 : result;
    }
}
