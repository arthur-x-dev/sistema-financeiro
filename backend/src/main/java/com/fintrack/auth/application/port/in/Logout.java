package com.fintrack.auth.application.port.in;

/** Porta de entrada do logout. */
public interface Logout {

    /**
     * Encerra a sessão do refresh token e revoga o access token do pedido. Voltar sem lançar quer dizer que a revogação
     * está gravada.
     *
     * @throws com.fintrack.shared.problem.ServicoIndisponivelException se o banco não respondeu; nada foi revogado
     */
    void logout(LogoutCommand comando);
}
