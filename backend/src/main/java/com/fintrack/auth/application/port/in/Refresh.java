package com.fintrack.auth.application.port.in;

/** Renova a sessão: troca o refresh token por outro da mesma família e emite um access token. */
public interface Refresh {

    /**
     * @throws com.fintrack.shared.problem.TokenReutilizadoException se o token já foi usado; a família cai inteira
     * @throws com.fintrack.shared.problem.NaoAutenticadoException em toda outra recusa, sem dizer qual
     */
    LoginResult refresh(RefreshCommand comando);
}
