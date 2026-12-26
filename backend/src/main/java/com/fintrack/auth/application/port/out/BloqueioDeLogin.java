package com.fintrack.auth.application.port.out;

/**
 * Bloqueio progressivo de quem erra a senha (D6): por e-mail no login, onde a conta existir ou não é indiferente, e por uma
 * chave própria do usuário na troca de senha.
 */
public interface BloqueioDeLogin {

    /** Conta a tentativa como falha ANTES de conferir a senha, num passo atômico; bloqueado, não conta. */
    Reserva reservar(String chave);

    /** A senha valeu: esquece as falhas e o degrau do bloqueio. */
    void liberar(String chave);
}
