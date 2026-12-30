package com.fintrack.transactions.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.anexos;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.transactions.attachments.ApoioDosAnexos.Pessoa;
import com.fintrack.transactions.attachments.ApoioDosAnexos.Resposta;
import com.fintrack.users.domain.event.AccountPurging;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0057: disco e banco sem transação comum: falhas de um e de outro, a corrida do teto e o expurgo. */
@IntegrationTest
@Tag("resiliencia")
@Tag("lgpd")
class AnexosFalhasIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource fonte;

    @Autowired
    ApplicationEventPublisher eventos;

    @Autowired
    PlatformTransactionManager gerente;

    @Value("${local.server.port}")
    int porta;

    @Value("${fintrack.attachments.dir:target/anexos}")
    String raiz;

    private ApoioDosAnexos api;

    @BeforeEach
    void preparar() {
        api = new ApoioDosAnexos(porta);
    }

    private Path pasta(Pessoa quem) {
        return Path.of(raiz, quem.id().toString());
    }

    private List<String> arquivos(Pessoa quem) throws IOException {
        if (!Files.isDirectory(pasta(quem))) {
            return List.of();
        }
        try (Stream<Path> tudo = Files.list(pasta(quem))) {
            return tudo.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private int linhas(Pessoa quem) {
        return jdbc.queryForObject("select count(*) from attachments where user_id = ?", Integer.class, quem.id());
    }

    // prova: disco que não grava é 503 provider-unavailable, sem linha · mata: 500 mudo; 201 com linha sem arquivo
    @Test
    void deve_responder_503_sem_deixar_linha_quando_o_disco_nao_grava() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        Files.createDirectories(Path.of(raiz));
        Files.writeString(pasta(ana), "test-arquivo-no-lugar-do-diretorio");

        Resposta r = api.anexar(ana, transacao, "a.pdf", pdf());

        assertThat(r.status()).as(r.corpo()).isEqualTo(503);
        assertThat(r.texto("$.type")).isEqualTo("urn:fintrack:problem:provider-unavailable");
        assertThat(linhas(ana)).isZero();
        Files.delete(pasta(ana));
    }

    // prova: banco que recusa a linha, na escrita ou no commit, não deixa arquivo · mata: arquivo sem compensação;
    // compensação que não cobre o commit
    @ParameterizedTest
    @ValueSource(strings = {"before insert on attachments for each row",
        "after insert on attachments deferrable initially deferred for each row"})
    void deve_apagar_o_arquivo_quando_o_banco_falha(String momento) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String nome = "test_falha_" + ana.id().toString().replace("-", "");
        String gatilho = momento.startsWith("after") ? "create constraint trigger " : "create trigger ";
        jdbc.execute("create function " + nome + "() returns trigger language plpgsql as $$ begin "
                + "raise exception 'test-falha'; end $$");
        try {
            jdbc.execute(gatilho + nome + " " + momento + " when (new.user_id = '" + ana.id() + "') execute function "
                    + nome + "()");

            Resposta r = api.anexar(ana, transacao, "a.pdf", pdf());

            assertThat(r.status()).as(r.corpo()).isEqualTo(500);
            assertThat(r.corpo()).doesNotContain("test-falha");
            assertThat(linhas(ana)).isZero();
            assertThat(arquivos(ana)).isEmpty();
        } finally {
            jdbc.execute("drop function " + nome + "() cascade");
        }
    }

    // prova: arquivo que sumiu é 503, a lista continua e a exclusão funciona · mata: 200 vazio; NoSuchFileException
    // como 500; exclusão que exige o arquivo
    @Test
    void deve_responder_503_no_download_do_arquivo_que_sumiu_e_deixar_apagar() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String anexo = api.anexado(ana, transacao, "a.pdf", pdf());
        Files.delete(pasta(ana).resolve(anexo));

        Resposta r = api.pedir("GET", anexos(transacao) + "/" + anexo, ana);

        assertThat(r.status()).as(r.corpo()).isEqualTo(503);
        assertThat(r.texto("$.type")).isEqualTo("urn:fintrack:problem:provider-unavailable");
        assertThat(api.pedir("GET", anexos(transacao), ana).texto("$[0].id")).isEqualTo(anexo);
        assertThat(api.pedir("DELETE", anexos(transacao) + "/" + anexo, ana).status()).isEqualTo(204);
    }

    private interface Escrita {
        void em(Connection conexao) throws SQLException;
    }

    /** Uma conexão de fora segura a transação; o envio tem de esperar por ela. */
    private Resposta atrasDe(Escrita escrita, Pessoa quem, UUID transacao) throws Exception {
        try (Connection fora = fonte.getConnection()) {
            fora.setAutoCommit(false);
            escrita.em(fora);
            CompletableFuture<Resposta> envio = CompletableFuture.supplyAsync(() -> {
                try {
                    return api.anexar(quem, transacao, "a.pdf", pdf());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            try {
                Resposta cedo = envio.get(1500, TimeUnit.MILLISECONDS);
                fora.rollback();
                throw new AssertionError("o envio não esperou a trava da transação: " + cedo.status());
            } catch (TimeoutException esperado) {
                fora.commit();
            } finally {
                fora.setAutoCommit(true);
            }
            return envio.get(15, TimeUnit.SECONDS);
        }
    }

    private static void sql(Connection c, String comando, Object... valores) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(comando)) {
            for (int i = 0; i < valores.length; i++) {
                p.setObject(i + 1, valores[i]);
            }
            p.execute();
        }
    }

    // prova: o teto se conta com a transação travada · mata: contar sem travar (o 5º de fora ainda não visto: 201).
    // «for no key update» de propósito: a FK da linha nova não esbarra nele, só quem trava a transação. «for share» é o que
    // um segundo envio pegaria se a trava fosse compartilhada: o envio também tem de esperar · mata: «for share»
    @ParameterizedTest
    @ValueSource(strings = {"for no key update", "for share"})
    void deve_contar_o_teto_com_a_transacao_travada(String trava) throws Exception {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        for (int i = 0; i < 4; i++) {
            api.anexado(ana, transacao, i + ".pdf", pdf());
        }

        Resposta r = atrasDe(c -> {
            sql(c, "select 1 from transactions where id = ? " + trava, transacao);
            sql(c, "insert into attachments (id, user_id, transaction_id, storage_key, file_name, content_type, "
                    + "size_bytes, sha256, created_at, updated_at, version) values (?, ?, ?, ?, 'f.pdf', "
                    + "'application/pdf', 1, sha256(''), now(), now(), 0)", UUID.randomUUID(), ana.id(), transacao,
                    "test-" + UUID.randomUUID());
        }, ana, transacao);

        assertThat(r.status()).as(r.corpo()).isEqualTo(413);
        assertThat(linhas(ana)).isEqualTo(5);
        assertThat(arquivos(ana)).hasSize(4);
    }

    // prova: a transação excluída enquanto o envio espera é 404, sem arquivo · mata: conferir antes de travar
    @Test
    void deve_responder_404_quando_a_transacao_e_excluida_durante_o_envio() throws Exception {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);

        Resposta r = atrasDe(c -> sql(c, "update transactions set deleted_at = now() where id = ?", transacao), ana,
                transacao);

        assertThat(r.status()).as(r.corpo()).isEqualTo(404);
        assertThat(linhas(ana)).isZero();
        assertThat(arquivos(ana)).isEmpty();
    }

    // prova: o expurgo desfeito não perde arquivo; o confirmado apaga linhas e arquivos só daquela pessoa; repetir não
    // falha · mata: apagar o arquivo antes do commit; arquivo esquecido; segunda vez com erro
    @Test
    void deve_apagar_os_arquivos_so_quando_o_expurgo_confirma() throws IOException {
        Pessoa ana = api.pessoa();
        Pessoa bia = api.pessoa();
        String deAna = api.anexado(ana, api.transacao(ana), "a.pdf", pdf());
        String deBia = api.anexado(bia, api.transacao(bia), "b.pdf", pdf());
        TransactionTemplate banco = new TransactionTemplate(gerente);
        AccountPurging evento = new AccountPurging(ana.id(), "test-" + ana.id() + "@exemplo.com");

        banco.executeWithoutResult(t -> {
            eventos.publishEvent(evento);
            t.setRollbackOnly();
        });
        assertThat(linhas(ana)).isEqualTo(1);
        assertThat(arquivos(ana)).containsExactly(deAna);

        banco.executeWithoutResult(t -> eventos.publishEvent(evento));
        assertThat(linhas(ana)).isZero();
        assertThat(pasta(ana)).doesNotExist();
        assertThat(arquivos(bia)).containsExactly(deBia);
        // as linhas das outras pessoas ficam · mata: «purge» sem o user_id
        assertThat(linhas(bia)).isEqualTo(1);

        banco.executeWithoutResult(t -> eventos.publishEvent(evento));
    }
}
