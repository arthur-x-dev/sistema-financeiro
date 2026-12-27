package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** O que se aproveita de um access token conferido. Os papéis ficam de fora: valem os do banco. */
public record VerifiedAccessToken(UUID sub, UUID jti, Instant expiraEm) {
}
