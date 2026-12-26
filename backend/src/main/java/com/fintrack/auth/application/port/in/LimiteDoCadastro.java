package com.fintrack.auth.application.port.in;

/** O limite de cadastros por IP. */
public interface LimiteDoCadastro {

    /** Conta um cadastro deste IP; acima do limite lança {@code LimiteExcedidoException}. */
    void exigir(String ip);
}
