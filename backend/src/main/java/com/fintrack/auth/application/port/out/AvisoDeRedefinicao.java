package com.fintrack.auth.application.port.out;

/** Porta de saída que leva o token à caixa do usuário; a falha sobe como exceção não verificada. */
public interface AvisoDeRedefinicao {

    void enviar(String email, String token);
}
