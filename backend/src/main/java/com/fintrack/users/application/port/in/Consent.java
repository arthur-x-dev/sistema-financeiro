package com.fintrack.users.application.port.in;

import java.time.Instant;
import java.util.UUID;

/** Um consentimento gravado; {@code revokedAt} nulo é o vigente. */
public record Consent(UUID id, ConsentPurpose purpose, String policyVersion, Instant grantedAt, Instant revokedAt) {
}
