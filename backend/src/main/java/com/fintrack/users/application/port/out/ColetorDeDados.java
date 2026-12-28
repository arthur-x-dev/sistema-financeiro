package com.fintrack.users.application.port.out;

import java.util.UUID;

/** Junta, em JSON, tudo o que o banco guarda sobre o usuário, sem segredo nem hash. */
public interface ColetorDeDados {

    String coletar(UUID usuario);
}
