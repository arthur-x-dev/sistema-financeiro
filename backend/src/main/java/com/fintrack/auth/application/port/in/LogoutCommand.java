package com.fintrack.auth.application.port.in;

import java.time.Instant;
import java.util.UUID;

/**
 * O pedido de saída: de quem é, qual access token cai e até quando ele valeria. {@code refreshToken} é nulo quando o
 * cookie não veio; ele e o IP ficam fora do {@code toString()}.
 */
public record LogoutCommand(UUID usuario, UUID jti, Instant expiraEm, String refreshToken, String ip) {

    @Override
    public String toString() {
        return "LogoutCommand[usuario=" + usuario + "]";
    }
}
