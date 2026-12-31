package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.infrastructure.ExpurgoDeContas;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0015, ADR-0002 B16: o expurgo deixa zero linha em TODA tabela com {@code user_id}, com o papel restrito da
 * aplicação, que não altera a trilha. Tabela nova com {@code user_id} quebra este teste até alguém semeá-la aqui, e
 * semeada ela só passa se o expurgo a apagar.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("lgpd")
@Tag("seguranca")
class LgpdExpurgoIT {

    @DynamicPropertySource
    static void bancoComDoisPapeis(DynamicPropertyRegistry registro) {
        DoisPapeis.registrar(registro);
    }

    @Autowired
    ExpurgoDeContas job;

    @Autowired
    TestClock relogio;

    @Value("${fintrack.attachments.dir:target/anexos}")
    String raiz;

    private final JdbcTemplate dono = new JdbcTemplate(DoisPapeis.comoDono());

    private final Map<String, Consumer<UUID>> semeaduras = Map.ofEntries(
            // M-0047: uma conta viva e uma excluída, as duas com instituição (a FK para users e institutions)
            Map.entry("accounts", id -> {
                String insert = "insert into accounts (id, user_id, institution_id, type, name, opening_balance, "
                        + "balance, balance_currency, balance_updated_at, created_at, updated_at, version, deleted_at) "
                        + "values (?, ?, (select id from institutions where name = 'Nubank'), 'CHECKING', 'Teste', 1, "
                        + "1, 'BRL', now(), now(), now(), 0, ";
                dono.update(insert + "null)", UUID.randomUUID(), id);
                dono.update(insert + "now())", UUID.randomUUID(), id);
            }),
            // M-0049: uma viva e uma apagada, presas por FK à conta e a uma categoria da própria pessoa: o expurgo só
            // passa se as transações saírem antes das duas
            Map.entry("transactions", id -> {
                UUID conta = UUID.randomUUID();
                UUID categoria = UUID.randomUUID();
                dono.update("insert into accounts (id, user_id, type, name, opening_balance, balance, "
                        + "balance_currency, balance_updated_at, created_at, updated_at, version) "
                        + "values (?, ?, 'CASH', 'Teste', 0, 0, 'BRL', now(), now(), now(), 0)", conta, id);
                dono.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                        + "values (?, ?, 'Teste do lançamento', 'EXPENSE', now(), now(), 0)", categoria, id);
                String insert = "insert into transactions (id, user_id, account_id, category_id, amount, currency, "
                        + "direction, status, booked_at, description, category_source, origin, international, "
                        + "created_at, updated_at, version, deleted_at) values (?, ?, ?, ?, 1, 'BRL', 'DEBIT', "
                        + "'POSTED', now(), 'Teste', 'USER', 'MANUAL', false, now(), now(), 0, ";
                dono.update(insert + "null)", UUID.randomUUID(), id, conta, categoria);
                dono.update(insert + "now())", UUID.randomUUID(), id, conta, categoria);
                // M-0066: importada presa à conexão pela FK, e suspeita de outra linha da mesma pessoa
                UUID conexao = UUID.randomUUID();
                UUID alvo = UUID.randomUUID();
                dono.update("insert into bank_connections (id, user_id, provider, status, created_at, updated_at, "
                        + "version) values (?, ?, 'simulado', 'REVOKED', now(), now(), 0)", conexao, id);
                dono.update(insert + "null)", alvo, id, conta, categoria);
                dono.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                        + "booked_at, description, category_source, origin, international, created_at, updated_at, "
                        + "version, bank_connection_id, external_id, duplicate_of_id) values (?, ?, ?, 1, 'BRL', "
                        + "'DEBIT', 'POSTED', now(), 'Teste', 'NONE', 'AGGREGATOR', false, now(), now(), 0, ?, "
                        + "'test-ext', ?)", UUID.randomUUID(), id, conta, conexao, alvo);
            }),
            // M-0057: a linha, presa por FK à transação, e o arquivo dela no disco
            Map.entry("attachments", id -> {
                UUID conta = UUID.randomUUID();
                UUID transacao = UUID.randomUUID();
                UUID anexo = UUID.randomUUID();
                dono.update("insert into accounts (id, user_id, type, name, opening_balance, balance, "
                        + "balance_currency, balance_updated_at, created_at, updated_at, version) "
                        + "values (?, ?, 'CASH', 'Teste', 0, 0, 'BRL', now(), now(), now(), 0)", conta, id);
                dono.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                        + "booked_at, description, category_source, origin, international, created_at, updated_at, "
                        + "version) values (?, ?, ?, 1, 'BRL', 'DEBIT', 'POSTED', now(), 'Teste', 'NONE', 'MANUAL', "
                        + "false, now(), now(), 0)", transacao, id, conta);
                dono.update("insert into attachments (id, user_id, transaction_id, storage_key, file_name, "
                        + "content_type, size_bytes, sha256, created_at, updated_at, version) values (?, ?, ?, ?, "
                        + "'teste.pdf', 'application/pdf', 1, sha256(''), now(), now(), 0)", anexo, id, transacao,
                        "test-" + anexo);
                try {
                    Path pasta = Files.createDirectories(Path.of(raiz, id.toString()));
                    Files.writeString(pasta.resolve(anexo.toString()), "test-comprovante");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }),
            // M-0056: uma viva e uma excluída, com uma ocorrência: as transações saem antes das recorrências, e as
            // duas antes da conta e da categoria
            Map.entry("recurrences", id -> {
                UUID conta = UUID.randomUUID();
                UUID categoria = UUID.randomUUID();
                UUID viva = UUID.randomUUID();
                dono.update("insert into accounts (id, user_id, type, name, opening_balance, balance, "
                        + "balance_currency, balance_updated_at, created_at, updated_at, version) "
                        + "values (?, ?, 'CASH', 'Teste da recorrência', 0, 0, 'BRL', now(), now(), now(), 0)", conta,
                        id);
                dono.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                        + "values (?, ?, 'Teste da recorrência', 'EXPENSE', now(), now(), 0)", categoria, id);
                String insert = "insert into recurrences (id, user_id, account_id, category_id, amount, currency, "
                        + "direction, description, rrule, next_occurrence, created_at, updated_at, version, "
                        + "deleted_at) values (?, ?, ?, ?, 1, 'BRL', 'DEBIT', 'Teste', 'FREQ=WEEKLY', '2026-01-15', "
                        + "now(), now(), 0, case when ? then now() end)";
                dono.update(insert, viva, id, conta, categoria, false);
                dono.update(insert, UUID.randomUUID(), id, conta, categoria, true);
                dono.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                        + "booked_at, description, category_source, origin, international, created_at, updated_at, "
                        + "version, recurrence_id, occurrence_date) values (?, ?, ?, 1, 'BRL', 'DEBIT', 'POSTED', "
                        + "now(), 'Teste', 'NONE', 'MANUAL', false, now(), now(), 0, ?, '2026-01-08')",
                        UUID.randomUUID(), id, conta, viva);
            }),
            // M-0064: com instituição, sem instituição, excluída e revogada que ainda guarda a credencial
            Map.entry("bank_connections", id -> {
                String insert = "insert into bank_connections (id, user_id, institution_id, provider, status, "
                        + "credentials_enc, credentials_key_id, created_at, updated_at, version, deleted_at) "
                        + "values (?, ?, cast(? as uuid), 'simulado', ?, convert_to('test-cifrado', 'UTF8'), 'test-kid', "
                        + "now(), now(), 0, case when ? then now() end)";
                UUID conexao = UUID.randomUUID();
                dono.update(insert, conexao, id, "019b76da-a800-7000-8000-000000000001", "ACTIVE", false);
                dono.update(insert, UUID.randomUUID(), id, null, "REVOKED", false);
                dono.update(insert, UUID.randomUUID(), id, null, "PENDING", true);
                // M-0065: conta presa à conexão pela FK: o expurgo só passa se as contas saírem antes
                dono.update("insert into accounts (id, user_id, type, name, opening_balance, balance, "
                        + "balance_currency, balance_updated_at, created_at, updated_at, version, bank_connection_id, "
                        + "external_id) values (?, ?, 'CASH', 'Teste conectada', 0, 0, 'BRL', now(), now(), now(), 0, "
                        + "?, 'test-ext-1')", UUID.randomUUID(), id, conexao);
            }),
            // M-0068: o aviso ligado a uma conexão da pessoa; a FK obriga a apagá-lo antes dela
            Map.entry("webhook_events", id -> {
                UUID conexao = UUID.randomUUID();
                dono.update("insert into bank_connections (id, user_id, provider, status, created_at, updated_at, "
                        + "version) values (?, ?, 'simulado', 'ACTIVE', now(), now(), 0)", conexao, id);
                dono.update("insert into webhook_events (id, provider, external_event_id, bank_connection_id, "
                        + "user_id, signed_at, received_at, payload, status) values (?, 'simulado', ?, ?, ?, now(), "
                        + "now(), '{}'::jsonb, 'PROCESSED')", UUID.randomUUID(), "test-evento-" + conexao, conexao, id);
            }),
            Map.entry("consents", id -> dono.update("insert into consents (id, user_id, purpose, policy_version, "
                    + "granted_at, created_at, updated_at, version) values (?, ?, 'TERMS', 'v1', now(), now(), now(), 0)",
                    UUID.randomUUID(), id)),
            // raiz e sucessor: a chave estrangeira de parent_id está em jogo
            Map.entry("refresh_tokens", id -> {
                UUID raiz = UUID.randomUUID();
                UUID familia = UUID.randomUUID();
                String insert = "insert into refresh_tokens (id, user_id, family_id, token_hash, parent_id, created_at, "
                        + "expires_at) values (?, ?, ?, sha256(convert_to(?, 'UTF8')), ?, now(), now())";
                dono.update(insert, raiz, id, familia, "test-raiz-" + raiz, null);
                dono.update(insert, UUID.randomUUID(), id, familia, "test-filho-" + raiz, raiz);
            }),
            Map.entry("password_reset_tokens", id -> dono.update("insert into password_reset_tokens (id, user_id, "
                    + "token_hash, expires_at) values (?, ?, sha256(convert_to(?, 'UTF8')), now())", UUID.randomUUID(), id,
                    "test-reset-" + id)),
            // M-0048: pai, filha e uma excluída; a chave estrangeira de parent_id está em jogo
            Map.entry("categories", id -> {
                UUID pai = UUID.randomUUID();
                String insert = "insert into categories (id, user_id, parent_id, name, kind, created_at, updated_at, "
                        + "version, deleted_at) values (?, ?, ?, ?, 'EXPENSE', now(), now(), 0, "
                        + "case when ? then now() end)";
                dono.update(insert, pai, id, null, "Teste Pai", false);
                dono.update(insert, UUID.randomUUID(), id, pai, "Teste Filha", false);
                dono.update(insert, UUID.randomUUID(), id, null, "Teste Excluida", true);
            }),
            // M-0051: uma regra viva e uma excluída; a FK para categories obriga a apagar as regras antes
            Map.entry("category_rules", id -> {
                UUID categoria = UUID.randomUUID();
                dono.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                        + "values (?, ?, ?, 'EXPENSE', now(), now(), 0)", categoria, id, "Teste Regra " + categoria);
                String insert = "insert into category_rules (id, user_id, category_id, match_field, match_type, "
                        + "pattern, priority, source, hit_count, created_at, updated_at, version, deleted_at) "
                        + "values (?, ?, ?, 'DESCRIPTION', 'CONTAINS', 'teste', 100, 'USER', 0, now(), now(), 0, "
                        + "case when ? then now() end)";
                dono.update(insert, UUID.randomUUID(), id, categoria, false);
                dono.update(insert, UUID.randomUUID(), id, categoria, true);
            }),
            Map.entry("data_exports", id -> dono.update("insert into data_exports (id, user_id, status, requested_at) "
                    + "values (?, ?, 'PENDING', now())", UUID.randomUUID(), id)),
            // M-0053: uma tag sem uso
            Map.entry("tags", id -> dono.update("insert into tags (id, user_id, name, created_at, updated_at, "
                    + "version) values (?, ?, 'Teste sem uso', now(), now(), 0)", UUID.randomUUID(), id)),
            // M-0053: vínculos de uma transação viva e de uma apagada: saem antes das transações e das tags
            Map.entry("transaction_tags", id -> {
                UUID conta = UUID.randomUUID();
                UUID tag = UUID.randomUUID();
                dono.update("insert into accounts (id, user_id, type, name, opening_balance, balance, "
                        + "balance_currency, balance_updated_at, created_at, updated_at, version) "
                        + "values (?, ?, 'CASH', 'Teste da tag', 0, 0, 'BRL', now(), now(), now(), 0)", conta, id);
                dono.update("insert into tags (id, user_id, name, created_at, updated_at, version) "
                        + "values (?, ?, 'Teste em uso', now(), now(), 0)", tag, id);
                for (boolean apagada : new boolean[] {false, true}) {
                    UUID transacao = UUID.randomUUID();
                    dono.update("insert into transactions (id, user_id, account_id, amount, currency, direction, "
                            + "status, booked_at, description, category_source, origin, international, created_at, "
                            + "updated_at, version, deleted_at) values (?, ?, ?, 1, 'BRL', 'DEBIT', 'POSTED', now(), "
                            + "'Teste', 'NONE', 'MANUAL', false, now(), now(), 0, case when ? then now() end)",
                            transacao, id, conta, apagada);
                    dono.update("insert into transaction_tags (transaction_id, tag_id, user_id) values (?, ?, ?)",
                            transacao, tag, id);
                }
            }));

    private List<String> tabelasComDono() {
        return dono.queryForList("select c.table_name from information_schema.columns c join information_schema.tables t "
                + "using (table_schema, table_name) where c.table_schema = 'public' and c.column_name = 'user_id' "
                + "and t.table_type = 'BASE TABLE' order by 1", String.class);
    }

    @Test
    void deve_apagar_toda_tabela_com_dono_como_o_papel_restrito_sem_alterar_a_trilha() {
        // prova: nenhuma tabela esquecida, sem GRANT faltando, trilha intocada · mata: tabela fora do expurgo; delete ou
        // update em audit_log (42501); ordem que bate em chave estrangeira
        List<String> tabelas = tabelasComDono();
        assertThat(tabelas).as("tabela nova com user_id: semeie-a aqui e apague-a no expurgo")
                .containsExactlyInAnyOrderElementsOf(semeaduras.keySet());
        UUID id = UUID.randomUUID();
        dono.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version, deleted_at) values (?, ?, 'test-hash', 'Teste', array['USER'], "
                + "'PENDING_DELETION', 'pt-BR', 'America/Sao_Paulo', now(), now(), 1, ?)", id,
                "test-" + id + "@exemplo.com", Timestamp.from(relogio.instant().minus(Duration.ofDays(31))));
        tabelas.forEach(t -> semeaduras.get(t).accept(id));
        dono.update("insert into audit_log (actor_user_id, action, entity_type, entity_id, occurred_at, details) "
                + "values (?, 'TESTE_ACAO', 'user', ?, now(), '{}')", id, id);
        String antes = dono.queryForObject("select row_to_json(a)::text from audit_log a where actor_user_id = ?",
                String.class, id);

        job.expurgar();

        // M-0048: as do sistema ficam · mata: «delete ... or user_id is null»
        assertThat(dono.queryForObject("select count(*) from categories where user_id is null", Integer.class))
                .isEqualTo(17);
        tabelas.forEach(t -> assertThat(dono.queryForObject("select count(*) from " + t + " where user_id = ?",
                Integer.class, id)).as(t).isZero());
        assertThat(dono.queryForObject("select count(*) from users where id = ?", Integer.class, id)).isZero();
        // M-0057: o expurgo leva os arquivos · mata: apagar só as linhas
        assertThat(Path.of(raiz, id.toString())).doesNotExist();
        assertThat(dono.queryForObject("select row_to_json(a)::text from audit_log a where actor_user_id = ?",
                String.class, id)).isEqualTo(antes);
    }
}
