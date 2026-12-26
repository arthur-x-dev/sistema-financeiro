package com.fintrack.auth.application.port.out;

import java.util.Optional;

/** Porta de saída que confere a assinatura, a forma e a validade do access token. */
public interface AccessTokenVerifier {

    /** Vazio se o token não vale por qualquer motivo; texto malformado é recusa, não exceção. */
    Optional<VerifiedAccessToken> verify(String token);
}
