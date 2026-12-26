package com.fintrack.auth.application.port.out;

/** Bloqueio progressivo por e-mail (D6). A conta existir ou não é indiferente: quem chama nem sabe. */
public interface BloqueioDeLogin {

    /** Conta a tentativa como falha ANTES de conferir a senha, num passo atômico; bloqueado, não conta. */
    Reserva reservar(String email);

    /** O login valeu: esquece as falhas e o degrau do bloqueio. */
    void liberar(String email);
}
