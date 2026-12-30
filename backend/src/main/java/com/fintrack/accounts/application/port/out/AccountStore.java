package com.fintrack.accounts.application.port.out;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** As contas gravadas. Tudo é filtrado pelo dono e, menos o expurgo, ignora as excluídas. */
public interface AccountStore {

    void insert(UUID userId, AccountView account);

    Optional<AccountView> find(UUID userId, UUID id);

    Pagina<AccountView> list(UUID userId, AccountType type, PedidoDePagina page);

    /**
     * Grava só o que o comando traz, na versão esperada. A abertura nova desloca o saldo pela diferença, na própria
     * escrita. Vazio se nada foi gravado.
     */
    Optional<AccountView> update(UpdateAccountCommand command, Instant now);

    /**
     * Soma {@code delta} ao saldo na própria escrita, sem subir a versão. {@code false} se não havia conta viva do dono.
     */
    boolean move(UUID userId, UUID id, Money delta, Instant now);

    /** {@code false} se não havia conta viva do dono com este id. */
    boolean softDelete(UUID userId, UUID id, Instant now);

    /** Apaga de vez as contas da pessoa, também as excluídas. */
    void purge(UUID userId);
}
