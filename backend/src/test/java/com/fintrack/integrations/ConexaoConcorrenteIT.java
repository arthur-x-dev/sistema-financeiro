package com.fintrack.integrations;

import static com.fintrack.integrations.Conexoes.ROTA;
import static com.fintrack.integrations.Conexoes.autenticado;
import static com.fintrack.integrations.Conexoes.consentida;
import static com.fintrack.integrations.Conexoes.iniciar;
import static com.fintrack.integrations.Conexoes.ler;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.Conexoes.Sessao;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.zaxxer.hikari.HikariDataSource;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0064: o clique duplo, o provedor fora de transação e a pessoa que muda de ideia no meio. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("concorrencia")
class ConexaoConcorrenteIT extends ComAgregador {

    private static final int THREADS = 8;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource fonte;

    private List<Map<String, Object>> linhas(Sessao s) {
        return jdbc.queryForList("select id, status, status_reason, provider_connection_ref, "
                + "credentials_enc is not null as com_credencial from bank_connections where user_id = ?", s.usuario());
    }

    @Test
    void deve_criar_uma_so_pendente_quando_muitos_cliques_chegam_juntos(ApiClient api) throws Exception {
        // prova: o índice único decide · mata: «consulta e depois insere» sem índice; violação do índice como 500;
        // provedor chamado por quem perdeu
        Sessao s = consentida(api);
        int antes = chamadasCom(ITAU);
        CountDownLatch largada = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Integer> status = new ArrayList<>();
        try {
            List<Future<Integer>> pedidos = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                pedidos.add(pool.submit(() -> {
                    largada.await();
                    return iniciar(api, s, ITAU).statusCode();
                }));
            }
            largada.countDown();
            for (Future<Integer> pedido : pedidos) {
                status.add(pedido.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(status).containsOnly(201, 409).filteredOn(st -> st == 201).hasSize(1);
        assertThat(linhas(s)).hasSize(1);
        assertThat(chamadasCom(ITAU) - antes).isEqualTo(1);
    }

    /** Dispara o POST no provedor lento e devolve o controle quando ele já foi chamado. */
    private Future<Response> noMeio(ExecutorService pool, ApiClient api, Sessao s) {
        return noMeio(pool, api, s, LENTO);
    }

    private Future<Response> noMeio(ExecutorService pool, ApiClient api, Sessao s, String instituicao) {
        int antes = chamadasCom(instituicao);
        Future<Response> resposta = pool.submit(() -> iniciar(api, s, instituicao));
        Awaits.PADRAO.until(() -> chamadasCom(instituicao) > antes);
        return resposta;
    }

    private int eventos(Object conexao) {
        return jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class,
                conexao);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'REVOKED'", "deleted_at = now()"})
    void deve_recusar_sem_tocar_na_linha_que_mudou_enquanto_o_provedor_respondia(String mudanca, ApiClient api)
            throws Exception {
        // prova (confronto): a segunda gravação é condicional no banco · mata: UPDATE do começo sem o estado ou sem o
        // deleted_at, que grava na linha que outro mudou e devolve o handoff
        Sessao s = consentida(api);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<Response> resposta = noMeio(thread, api, s);
            jdbc.update("update bank_connections set " + mudanca + " where user_id = ?", s.usuario());

            Response r = resposta.get(30, TimeUnit.SECONDS);

            ProblemaHttp.exige(r, 409, "conflict", ROTA);
            assertThat(r.asString()).doesNotContain("handoff");
        } finally {
            thread.shutdownNow();
        }
        assertThat(linhas(s)).singleElement().satisfies(l -> {
            assertThat(l).containsEntry("provider_connection_ref", null).containsEntry("com_credencial", false);
            assertThat(eventos(l.get("id"))).isEqualTo(1);
        });
    }

    @Test
    void deve_manter_o_estado_que_outro_gravou_quando_o_provedor_falha_depois(ApiClient api) throws Exception {
        // prova (confronto): o ERROR só vale para a pendente · mata: UPDATE do estado sem a condição no estado antigo
        Sessao s = consentida(api);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<Response> resposta = noMeio(thread, api, s, LENTO_E_FORA);
            jdbc.update("update bank_connections set status = 'ACTIVE' where user_id = ?", s.usuario());

            ProblemaHttp.exige(resposta.get(30, TimeUnit.SECONDS), 503, "provider-unavailable", ROTA);
        } finally {
            thread.shutdownNow();
        }
        assertThat(linhas(s)).singleElement().satisfies(l -> {
            assertThat(l).containsEntry("status", "ACTIVE").containsEntry("status_reason", null);
            assertThat(eventos(l.get("id"))).isEqualTo(1);
        });
    }

    @Test
    void deve_responder_500_sem_repetir_a_referencia_quando_o_provedor_a_da_a_duas_conexoes(ApiClient comContrato,
            CapturedOutput log) throws Exception {
        // prova (confronto): a violação da referência única não leva o texto do banco ao log · mata: relançar a
        // DataIntegrityViolationException, cujo detalhe traz a referência; 409 como se fosse clique duplo
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        Sessao s = consentida(api);
        Sessao outra = consentida(api);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        String referencia;
        Response r;
        try {
            Future<Response> resposta = noMeio(thread, api, s);
            referencia = "sim-" + linhas(s).get(0).get("id");
            jdbc.update("insert into bank_connections (id, user_id, provider, provider_connection_ref, status, "
                    + "created_at, updated_at, version) values (gen_random_uuid(), ?, 'simulado', ?, 'ACTIVE', now(), "
                    + "now(), 0)", outra.usuario(), referencia);
            r = resposta.get(30, TimeUnit.SECONDS);
        } finally {
            thread.shutdownNow();
        }

        ProblemaHttp.exige(r, 500, "internal", ROTA);
        assertThat(r.asString()).doesNotContain(referencia, "handoff");
        assertThat(log.getAll()).contains("violacao ao gravar o comeco da conexao")
                .doesNotContain(referencia, "test-credencial-", "test-handoff-");
        assertThat(linhas(s)).singleElement().satisfies(l -> assertThat(l).containsEntry("status", "PENDING")
                .containsEntry("provider_connection_ref", null).containsEntry("com_credencial", false));
    }

    @Test
    void deve_chamar_o_provedor_com_a_pendente_commitada_e_sem_conexao_de_banco_presa(ApiClient api)
            throws Exception {
        // prova: as duas transações · mata: uma transação só em volta da chamada (a linha não aparece e o pool fica
        // com uma conexão presa); gravar a PENDING depois da resposta
        Sessao s = consentida(api);
        HikariDataSource pool = fonte.unwrap(HikariDataSource.class);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<Response> resposta = noMeio(thread, api, s);

            Awaits.com(java.time.Duration.ofSeconds(2)).untilAsserted(() -> {
                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
                assertThat(resposta.isDone()).isFalse();
            });
            assertThat(linhas(s)).singleElement().satisfies(l -> assertThat(l).containsEntry("status", "PENDING")
                    .containsEntry("provider_connection_ref", null).containsEntry("com_credencial", false));
            assertThat(resposta.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        } finally {
            thread.shutdownNow();
        }
    }

    private void esperarRevogada(Future<Response> resposta, ApiClient api, Sessao s) throws Exception {
        Response r = resposta.get(30, TimeUnit.SECONDS);
        ProblemaHttp.exige(r, 409, "conflict", ROTA);
        assertThat(r.asString()).doesNotContain("handoff");
        assertThat(linhas(s)).singleElement().satisfies(l -> {
            assertThat(l).containsEntry("status", "REVOKED").containsEntry("status_reason", "CONSENT_WITHDRAWN")
                    .containsEntry("com_credencial", true);
            assertThat(l.get("provider_connection_ref")).isEqualTo("sim-" + l.get("id"));
            assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ?", Integer.class,
                    l.get("id"))).isEqualTo(2);
        });
    }

    @Test
    void deve_nascer_revogada_quando_o_consentimento_e_retirado_no_meio(ApiClient api) throws Exception {
        // prova: nada de handoff para quem retirou, e a credencial fica para a revogação no provedor · mata: conferir o
        // consentimento só na primeira transação; descartar a credencial que o provedor já emitiu
        Sessao s = consentida(api);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<Response> resposta = noMeio(thread, api, s);
            assertThat(autenticado(api, s).delete(Conexoes.CONSENTIMENTOS + "/BANK_SHARING").statusCode())
                    .isEqualTo(204);

            esperarRevogada(resposta, api, s);
        } finally {
            thread.shutdownNow();
        }
        assertThat(ler(api, s, ROTA).jsonPath().getList("content.status", String.class)).containsExactly("REVOKED");
    }

    @Test
    void deve_nascer_revogada_quando_a_exclusao_da_conta_e_pedida_no_meio(ApiClient api) throws Exception {
        // prova: usuário que não está mais ACTIVE · mata: conferir só o consentimento, que o pedido de exclusão não
        // revoga
        Sessao s = consentida(api);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<Response> resposta = noMeio(thread, api, s);
            int status = autenticado(api, s).contentType("application/json")
                    .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA))).delete("/api/v1/users/me")
                    .statusCode();
            assertThat(status).isBetween(200, 204);

            esperarRevogada(resposta, api, s);
        } finally {
            thread.shutdownNow();
        }
    }
}
