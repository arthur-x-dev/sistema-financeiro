package com.fintrack.accounts.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Vazio se a conta não existe, foi excluída ou é de outra pessoa. */
public interface FindAccount {

    Optional<AccountView> find(UUID userId, UUID id);
}
