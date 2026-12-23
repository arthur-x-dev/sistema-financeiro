package com.fintrack.auth.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Porta de saída da assinatura do access token. */
public interface AccessTokenIssuer {

    String issue(UUID sub, List<String> roles, UUID jti, Instant issuedAt, Instant expiresAt);
}
