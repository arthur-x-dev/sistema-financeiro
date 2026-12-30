package com.fintrack.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.LinkBankAccounts;
import com.fintrack.accounts.application.port.in.LinkBankAccountsCommand;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** M-0065, B9: o saldo do banco contra um lançamento em curso, a entrega dobrada, a adoção disputada e o PATCH. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class SaldoInformadoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_065;
    private static final UUID NUBANK = UUID.fromString("019b76da-a800-7000-8000-000000000001");

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Autowired
    LinkBankAccounts ligar;

    @Autowired
    UpdateAccount editar;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return jdbc().queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc().update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID conexao(UUID dono) {
        UUID id = UUID.randomUUID();
        jdbc().update("insert into bank_connections (id, user_id, institution_id, provider, status, created_at, "
                + "updated_at, version) values (?, ?, ?, 'simulado', 'ACTIVE', now(), now(), 0)", id, dono, NUBANK);
        return id;
    }

    private UUID manual(UUID dono) {
        UUID id = UUID.randomUUID();
        jdbc().update("insert into accounts (id, user_id, institution_id, type, name, number_masked, "
                + "opening_balance, balance, balance_currency, balance_updated_at, created_at, updated_at, version) "
                + "values (?, ?, ?, 'CHECKING', 'Teste Manual', '0042', 100, 100, 'BRL', now(), now(), now(), 0)",
                id, dono, NUBANK);
        return id;
    }

    private Map<String, UUID> entregar(UUID dono, UUID conexao) {
        return ligar.link(new LinkBankAccountsCommand(dono, conexao, NUBANK, List.of(new BankAccount("test-ext-1",
                AccountType.CHECKING, "Teste do Banco", "0042", new CurrencyCode("BRL"),
                Money.of("500.00", "BRL")))));
    }

    private int contasDe(UUID dono) {
        return jdbc().queryForObject("select count(*) from accounts where user_id = ?", Integer.class, dono);
    }

    /** Prende toda escrita do tipo {@code evento} antes dela, espera as duas chamadas pararem e solta. */
    private <T> List<T> aoMesmoTempo(String evento, Callable<T> primeira, Callable<T> segunda) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_conta() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock_shared(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_conta before " + evento + " on accounts "
                    + "for each row execute function test_segura_conta()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<T> a = pool.submit(primeira);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<T> b = pool.submit(segunda);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_conta on accounts");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_contar_o_lancamento_em_curso_na_abertura_que_o_saldo_informado_ajusta() throws Exception {
        // prova: 5.1 regra 7 · mata: ler saldo e abertura, subtrair em Java e gravar (a abertura sairia 500 e a conta
        // deixaria de fechar); somar o lançamento por cima do informado
        UUID dono = usuario();
        UUID conta = manual(dono);
        UUID conexao = conexao(dono);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection lancamento = banco.getConnection()) {
            lancamento.setAutoCommit(false);
            sql(lancamento, "update accounts set balance = balance + 25 where id = '" + conta + "'");
            Future<Map<String, UUID>> entrega = pool.submit(() -> entregar(dono, conexao));
            Awaits.PADRAO.until(() -> entrega.isDone() || esperandoTrava() >= 1);
            lancamento.commit();
            assertThat(entrega.get(30, TimeUnit.SECONDS)).containsExactly(Map.entry("test-ext-1", conta));
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc().queryForMap("select balance::text as saldo, opening_balance::text as abertura "
                + "from accounts where id = ?", conta))
                .containsEntry("saldo", "500.0000").containsEntry("abertura", "475.0000");
    }

    @Test
    void deve_criar_uma_conta_so_quando_a_mesma_conexao_e_entregue_duas_vezes_ao_mesmo_tempo() throws Exception {
        // prova: entrega dobrada, com as duas já passadas da busca · mata: sem índice único (duas contas); insert sem
        // «on conflict» (a segunda lança)
        UUID dono = usuario();
        UUID conexao = conexao(dono);

        List<Map<String, UUID>> ids = aoMesmoTempo("insert", () -> entregar(dono, conexao),
                () -> entregar(dono, conexao));

        assertThat(ids.get(0)).containsOnlyKeys("test-ext-1").isEqualTo(ids.get(1));
        assertThat(contasDe(dono)).isEqualTo(1);
    }

    @Test
    void deve_dar_a_candidata_a_uma_conexao_so_e_criar_a_conta_da_outra() throws Exception {
        // prova: adoção disputada · mata: update da adoção sem «bank_connection_id is null» (a segunda rouba a conta
        // e a primeira fica com um id que já não é dela)
        UUID dono = usuario();
        UUID manual = manual(dono);
        UUID uma = conexao(dono);
        UUID outra = conexao(dono);

        List<Map<String, UUID>> ids = aoMesmoTempo("update", () -> entregar(dono, uma), () -> entregar(dono, outra));

        UUID primeira = ids.get(0).get("test-ext-1");
        UUID segunda = ids.get(1).get("test-ext-1");
        assertThat(primeira).isNotEqualTo(segunda);
        assertThat(List.of(primeira, segunda)).contains(manual);
        assertThat(contasDe(dono)).isEqualTo(2);
        assertThat(jdbc().queryForList("select bank_connection_id from accounts where user_id = ?", UUID.class, dono))
                .containsExactlyInAnyOrder(uma, outra);
    }

    @Test
    void deve_recusar_a_abertura_quando_a_conta_vira_conectada_no_meio_do_patch() throws Exception {
        // prova: a recusa vale na escrita · mata: conferir a conexão só na leitura; a adoção não sobe a versão
        UUID dono = usuario();
        UUID conta = manual(dono);
        UUID conexao = conexao(dono);
        UpdateAccountCommand comando = new UpdateAccountCommand(dono, conta, 0, null, Money.of("1.00", "BRL"), null,
                null, null, null, null, Set.of(), null);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection adocao = banco.getConnection()) {
            adocao.setAutoCommit(false);
            sql(adocao, "update accounts set bank_connection_id = '" + conexao + "', external_id = 'test-ext-1' "
                    + "where id = '" + conta + "'");
            Future<?> edicao = pool.submit(() -> editar.update(comando));
            Awaits.PADRAO.until(() -> edicao.isDone() || esperandoTrava() >= 1);
            adocao.commit();
            assertThatThrownBy(() -> edicao.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(ConflitoException.class);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc().queryForObject("select opening_balance::text from accounts where id = ?", String.class,
                conta)).isEqualTo("100.0000");
    }
}
