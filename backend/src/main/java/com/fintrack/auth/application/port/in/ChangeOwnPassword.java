package com.fintrack.auth.application.port.in;

/** Porta de entrada da troca da própria senha. */
public interface ChangeOwnPassword {

    /**
     * Troca a senha, encerra todas as sessões e devolve uma nova para quem pediu.
     *
     * @throws com.fintrack.shared.problem.SenhaAtualIncorretaException se a senha atual não confere
     * @throws com.fintrack.shared.problem.LimiteExcedidoException se houve erros demais; nem a senha certa passa
     */
    LoginResult change(ChangeOwnPasswordCommand comando);
}
