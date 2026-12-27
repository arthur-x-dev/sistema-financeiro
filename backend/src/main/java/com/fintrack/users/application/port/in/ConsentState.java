package com.fintrack.users.application.port.in;

import java.time.Instant;

/** A situação atual de uma finalidade; o que não existe é nulo (tudo, em {@link ConsentStatus#NOT_GRANTED}). */
public record ConsentState(ConsentPurpose purpose, ConsentStatus status, String policyVersion, Instant grantedAt,
        Instant revokedAt) {
}
