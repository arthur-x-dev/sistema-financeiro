package com.fintrack.auth.application.port.out;

import java.util.UUID;

/** O que {@code auth} guarda de uma conta no banco. Participa da transação de quem chama. */
public interface DadosDeAutenticacao {

    void apagar(UUID usuario);
}
