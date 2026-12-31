package com.fintrack.accounts.application.port.out;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * As contas gravadas. Tudo é filtrado pelo dono e, menos o expurgo e a busca por id externo, ignora as excluídas.
 */
public interface AccountStore {

    void insert(UUID userId, AccountView account);

    Optional<AccountView> find(UUID userId, UUID id);

    Pagina<AccountView> list(UUID userId, AccountType type, PedidoDePagina page);

    /**
     * Grava só o que o comando traz, na versão esperada. A abertura nova desloca o saldo pela diferença, na própria
     * escrita. Vazio se nada foi gravado, inclusive quando o comando traz a abertura e a conta é conectada.
     */
    Optional<AccountView> update(UpdateAccountCommand command, Instant now);

    /**
     * Soma {@code delta} ao saldo na própria escrita, sem subir a versão. {@code false} se não havia conta viva do dono.
     */
    boolean move(UUID userId, UUID id, Money delta, Instant now);

    /** {@code false} se não havia conta viva do dono com este id. */
    boolean softDelete(UUID userId, UUID id, Instant now);

    /** A conta já ligada a uma conta externa de uma conexão. */
    record Linked(UUID id, CurrencyCode currency, boolean deleted) {
    }

    /** Também a excluída: é por ela que a conta não renasce. */
    Optional<Linked> findByExternalId(UUID userId, UUID connectionId, String externalId);

    /** As contas vivas e sem conexão que têm esta instituição, este tipo, esta moeda e estes últimos 4 dígitos. */
    List<UUID> findAdoptable(UUID userId, UUID institutionId, AccountType type, CurrencyCode currency,
            String numberLast4);

    /**
     * Liga a candidata à conta externa. {@code false} se ela já não estava viva e sem conexão, ou deixou de ter a
     * instituição, o tipo, a moeda e os últimos 4 dígitos pelos quais foi achada.
     */
    boolean adopt(UUID userId, UUID id, UUID connectionId, UUID institutionId, BankAccount account, Instant now);

    /**
     * Grava a conta presa à conexão de {@link AccountView#bankConnectionId()}. {@code false} se a conexão já tinha uma
     * conta com este id externo, e então nada é gravado.
     */
    boolean insertLinked(UUID userId, AccountView account, String externalId);

    /**
     * O saldo passa a ser o informado, e a abertura se ajusta na própria escrita para o saldo seguir sendo a abertura
     * mais as efetivadas. Não sobe a versão nem grava saldo de moeda diferente da conta.
     */
    void reportBalance(UUID userId, UUID id, Money balance, Instant now);

    /** Apaga de vez as contas da pessoa, também as excluídas. */
    void purge(UUID userId);
}
