package com.fintrack.transactions;

import static com.fintrack.transactions.ApoioDaIngestao.doBanco;
import static com.fintrack.transactions.ApoioDaIngestao.item;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.IngestTransactions.Report;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0066: o mesmo lote de várias threads, e a corrida com a exclusão de categoria. */
@IntegrationTest
@Tag("concorrencia")
class IngestaoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_066;

    @Autowired
    IngestTransactions ingestao;

    @Autowired
    DeleteCategory excluirCategoria;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource banco;

    private ApoioDaIngestao apoio;
    private UUID dono;
    private UUID conexao;
    private UUID conta;

    @BeforeEach
    void semear() {
        apoio = new ApoioDaIngestao(jdbc);
        dono = apoio.pessoa();
        conexao = apoio.conexao(dono);
        conta = apoio.conta(dono, conexao);
    }

    private List<Report> vinte(IngestTransactions.Batch lote) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            CyclicBarrier juntas = new CyclicBarrier(20);
            List<Future<Report>> pedidos = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                pedidos.add(pool.submit(() -> {
                    juntas.await(30, TimeUnit.SECONDS);
                    return ingestao.ingest(lote);
                }));
            }
            List<Report> feitos = new ArrayList<>();
            for (Future<Report> pedido : pedidos) {
                feitos.add(pedido.get(60, TimeUnit.SECONDS));
            }
            return feitos;
        } finally {
            pool.shutdownNow();
        }
    }

    private static IngestTransactions.Batch cinco(UUID dono, UUID conexao, UUID conta, Status estado) {
        return doBanco(dono, conexao, item("test-1", conta, "1.00", estado), item("test-2", conta, "2.00", estado),
                item("test-3", conta, "3.00", estado), item("test-4", conta, "4.00", estado),
                item("test-5", conta, "5.00", estado));
    }

    @Test
    void deve_gravar_cada_uma_uma_vez_quando_vinte_threads_mandam_o_mesmo_lote() throws Exception {
        // prova: o «Pronto quando» · mata: ler e inserir sem a chave; saldo ou evento de quem perdeu; versão sem trava
        // na efetivação (duas somas)
        List<Report> pendentes = vinte(cinco(dono, conexao, conta, Status.PENDING));

        assertThat(pendentes).extracting(Report::created).containsOnly(0, 5)
                .filteredOn(c -> c == 5).hasSize(1);
        assertThat(apoio.linhas(dono)).hasSize(5);
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("0");

        List<Report> efetivadas = vinte(cinco(dono, conexao, conta, Status.POSTED));

        assertThat(efetivadas).extracting(Report::updated).containsOnly(0, 5).filteredOn(u -> u == 5).hasSize(1);
        assertThat(apoio.linhas(dono)).hasSize(5).extracting(l -> l.get("version")).containsOnly(1L);
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-15");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
        assertThat(apoio.eventos(dono)).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nao_deve_esperar_quem_esta_anexando_um_comprovante_a_linha(boolean adota) throws Exception {
        // prova: a linha que a ingestão muda (adotada: conexão e id externo; ou efetivada) não disputa com a chave
        // estrangeira de quem insere comprovante ou tag nela · mata: único sem predicado sobre o id externo (1º caso);
        // «for update» na trava ou na releitura (os dois): a ingestão fica esperando, e é o caminho do deadlock
        ingestao.ingest(doBanco(dono, conexao, item("test-velho", conta, "30.00", Status.PENDING)));
        UUID transacao = apoio.id(dono, "test-velho");
        UUID atual = conexao;
        if (adota) {
            atual = apoio.conexao(dono);
            jdbc.update("update accounts set bank_connection_id = ? where id = ?", atual, conta);
        }
        IngestTransactions.Batch lote = doBanco(dono, atual,
                item(adota ? "test-novo" : "test-velho", conta, "30.00", Status.POSTED));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection anexando = banco.getConnection()) {
            anexando.setAutoCommit(false);
            sql(anexando, "insert into attachments (id, user_id, transaction_id, storage_key, file_name, content_type, "
                    + "size_bytes, sha256, created_at, updated_at, version) values (gen_random_uuid(), '" + dono
                    + "', '" + transacao + "', 'test-" + transacao + "', 'teste.pdf', 'application/pdf', 1, "
                    + "sha256(''), now(), now(), 0)");
            try {
                Future<Report> ingerindo = pool.submit(() -> ingestao.ingest(lote));

                assertThat(ingerindo.get(20, TimeUnit.SECONDS)).isEqualTo(new Report(0, 1, 0, 0, 0));
            } finally {
                anexando.rollback();
                anexando.setAutoCommit(true);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-30");
    }

    @Test
    void nao_deve_reviver_na_adocao_o_que_a_pessoa_apaga_ao_mesmo_tempo() throws Exception {
        // prova: a candidata é lida sem trava, e a versão no WHERE é o que segura «apagada não volta» · mata: escrever
        // sem conferir a versão (a adoção desfaz a exclusão e o saldo deixa de fechar)
        ingestao.ingest(doBanco(dono, conexao, item("test-velho", conta, "30.00", Status.POSTED)));
        UUID transacao = apoio.id(dono, "test-velho");
        UUID nova = apoio.conexao(dono);
        jdbc.update("update accounts set bank_connection_id = ? where id = ?", nova, conta);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection apagando = banco.getConnection()) {
            apagando.setAutoCommit(false);
            try {
                sql(apagando, "update transactions set deleted_at = now(), version = version + 1 where id = '"
                        + transacao + "'");
                sql(apagando, "update accounts set balance = balance + 30 where id = '" + conta + "'");
                Future<Report> ingerindo = pool.submit(() -> ingestao
                        .ingest(doBanco(dono, nova, item("test-novo", conta, "30.00", Status.POSTED))));
                Awaits.PADRAO.until(() -> ingerindo.isDone() || esperandoTrava() >= 1);
                apagando.commit();

                assertThat(ingerindo.get(20, TimeUnit.SECONDS)).isEqualTo(new Report(0, 0, 1, 0, 0));
            } finally {
                apagando.rollback();
                apagando.setAutoCommit(true);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(apoio.linhas(dono)).singleElement().satisfies(l -> {
            assertThat(l.get("deleted_at")).isNotNull();
            assertThat(l).containsEntry("external_id", "test-novo").containsEntry("bank_connection_id", nova);
        });
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("0");
        assertThat(apoio.sobra(conta)).isEqualByComparingTo("0");
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return jdbc.queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    @Test
    void nao_deve_travar_em_cruz_com_a_exclusao_da_categoria() throws Exception {
        // prova: 5.1 regra 5, a página inteira categorizada antes da primeira linha · mata: categorizar depois de
        // travar ou gravar linha (deadlock: um dos dois falha)
        UUID categoria = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) values "
                + "(?, ?, 'Teste Corrida', 'EXPENSE', now(), now(), 0)", categoria, dono);
        ingestao.ingest(doBanco(dono, conexao, item("test-a", conta, "1.00", Status.POSTED)));
        jdbc.update("update transactions set category_id = ?, category_source = 'USER' where user_id = ?", categoria,
                dono);
        jdbc.update("insert into category_rules (id, user_id, category_id, match_field, match_type, pattern, priority, "
                + "source, hit_count, created_at, updated_at, version) values (?, ?, ?, 'DESCRIPTION', 'CONTAINS', "
                + "'mercado', 100, 'USER', 0, now(), now(), 0)", UUID.randomUUID(), dono, categoria);
        IngestTransactions.Batch lote = doBanco(dono, conexao, item("test-a", conta, "9.00", Status.POSTED),
                new IngestTransactions.Item("test-b", conta, com.fintrack.shared.money.Money.of("2.00", "BRL"),
                        IngestTransactions.Direction.DEBIT, Status.POSTED, ApoioDaIngestao.QUANDO, "Teste Mercado",
                        null));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_ingestao() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_ingestao before update on transactions for each row "
                    + "when (old.user_id = '" + dono + "') execute function test_segura_ingestao()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<?> ingerindo = pool.submit(() -> ingestao.ingest(lote));
                Awaits.PADRAO.until(() -> ingerindo.isDone() || esperandoTrava() >= 1);
                Future<?> excluindo = pool.submit(() -> excluirCategoria
                        .delete(new DeleteCategory.Command(dono, categoria, "203.0.113.7")));
                Awaits.PADRAO.until(() -> excluindo.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                ingerindo.get(30, TimeUnit.SECONDS);
                excluindo.get(30, TimeUnit.SECONDS);
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_ingestao on transactions");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(apoio.linhas(dono)).hasSize(2).allSatisfy(l -> {
            assertThat(l.get("category_id")).isNull();
            assertThat(l).containsEntry("category_source", "NONE");
        });
        assertThat(apoio.saldo(conta)).isEqualByComparingTo("-11");
    }
}
