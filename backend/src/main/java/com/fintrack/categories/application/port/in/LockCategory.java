package com.fintrack.categories.application.port.in;

import java.util.Optional;
import java.util.UUID;

/**
 * Como {@link FindCategory}, segurando a categoria até o fim da transação de quem chama: ela não é excluída enquanto
 * alguém a grava. A trava é compartilhada, e quem só a usa não espera por quem também só a usa.
 */
public interface LockCategory {

    Optional<Category> lock(UUID user, UUID id);
}
