package com.fintrack.transactions;

import com.fintrack.shared.money.Money;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0066: uma pessoa nova com conexão e contas, direto no banco, e o que se lê de volta. */
final class ApoioDaIngestao {

    static final Instant QUANDO = Instant.parse("2026-01-10T15:00:00Z");

    private final JdbcTemplate jdbc;

    ApoioDaIngestao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    UUID pessoa() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    /** Revogada: o único parcial de uma pendente por pessoa não entra na conta. */
    UUID conexao(UUID dono) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into bank_connections (id, user_id, provider, status, created_at, updated_at, version) "
                + "values (?, ?, 'simulado', 'ACTIVE', now(), now(), 0)", id, dono);
        return id;
    }

    /** Conta que abre em zero; com conexão, presa a ela. */
    UUID conta(UUID dono, UUID conexao) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version, bank_connection_id, external_id) "
                + "values (?, ?, 'CHECKING', 'Teste', 0, 0, 'BRL', now(), now(), now(), 0, ?, ?)", id, dono, conexao,
                conexao == null ? null : "test-conta-" + id);
        return id;
    }

    static IngestTransactions.Item item(String id, UUID conta, String valor, Transaction.Status estado) {
        return new IngestTransactions.Item(id, conta, Money.of(valor, "BRL"), IngestTransactions.Direction.DEBIT,
                estado, QUANDO, "Teste Padaria", null);
    }

    static IngestTransactions.Batch doBanco(UUID dono, UUID conexao, IngestTransactions.Item... itens) {
        return new IngestTransactions.Batch(dono, conexao, Transaction.Origin.AGGREGATOR, List.of(itens));
    }

    static IngestTransactions.Batch doArquivo(UUID dono, IngestTransactions.Item... itens) {
        return new IngestTransactions.Batch(dono, null, Transaction.Origin.OFX, List.of(itens));
    }

    List<Map<String, Object>> linhas(UUID dono) {
        return jdbc.queryForList("select id, account_id, amount::text as valor, status, origin, description, "
                + "category_id, category_source, bank_connection_id, external_id, duplicate_of_id, version, "
                + "created_by, deleted_at, withdrawn_at from transactions where user_id = ? order by external_id", dono);
    }

    UUID id(UUID dono, String idExterno) {
        return jdbc.queryForObject("select id from transactions where user_id = ? and external_id = ?", UUID.class,
                dono, idExterno);
    }

    BigDecimal saldo(UUID conta) {
        return jdbc.queryForObject("select balance from accounts where id = ?", BigDecimal.class, conta);
    }

    /** Saldo menos abertura menos a soma das efetivadas vivas: zero. */
    BigDecimal sobra(UUID conta) {
        return jdbc.queryForObject("select a.balance - a.opening_balance - coalesce((select sum(case t.direction "
                + "when 'CREDIT' then t.amount else -t.amount end) from transactions t where t.account_id = a.id "
                + "and t.deleted_at is null and t.status = 'POSTED'), 0) from accounts a where a.id = ?",
                BigDecimal.class, conta);
    }

    int eventos(UUID dono) {
        return jdbc.queryForObject("select count(*) from outbox_events where event_type = 'TransactionCreated' "
                + "and payload -> 'data' ->> 'userId' = ?", Integer.class, dono.toString());
    }
}
