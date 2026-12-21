package com.fiap.mekano.serverless.auth.domain;

import java.time.Instant;
import java.util.Optional;

/** Estado do contador depois de registrar uma tentativa errada. */
public record FailureResult(int attempts, Optional<Instant> blockedUntil) {
}
