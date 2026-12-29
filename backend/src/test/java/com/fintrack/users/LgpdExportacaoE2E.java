package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.ProcessDataExports;
import com.fintrack.users.infrastructure.GeracaoDeExportacoes;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0014, a exportação de ponta a ponta (ADR-0002 E2E 6): o pedido, o job, a leitura e o prazo. O cron é «-» nos testes;
 * quem atende é o caso de uso, chamado aqui.
 */
@E2ETest
@Tag("seguranca")
@Tag("lgpd")
class LgpdExportacaoE2E {

    private static final String ROTA = "/api/v1/users/me/data-exports";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    ProcessDataExports processo;

    @Autowired
    GeracaoDeExportacoes job;

    private record Sessao(UUID usuario, String email, String access) {
    }

    private static String login(ApiClient api, String email) {
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r.jsonPath().getString("accessToken");
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), email, login(api, email));
    }

    private static Response pedir(ApiClient api, Sessao s) {
        return pedirCom(api, s, Cadastros.SENHA);
    }

    private static Response pedirCom(ApiClient api, Sessao s, String senha) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", senha))).post(ROTA);
    }

    private List<String> acoes(UUID usuario) {
        return jdbc.queryForList("select action from audit_log where actor_user_id = ? and action like "
                + "'DATA_EXPORT%' order by id", String.class, usuario);
    }

    private static Response ler(ApiClient api, String access, String id) {
        return api.requisicao().header("Authorization", "Bearer " + access).get(ROTA + "/" + id);
    }

    private static String pedido(ApiClient api, Sessao s) {
        Response r = pedir(api, s);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(202);
        return r.jsonPath().getString("id");
    }

    private int linhas(UUID usuario) {
        return jdbc.queryForObject("select count(*) from data_exports where user_id = ?", Integer.class, usuario);
    }

    @Test
    void deve_pedir_gerar_e_entregar_o_export_sem_nenhum_hash(ApiClient api) {
        // prova: o fluxo inteiro · mata: 200/201 no lugar do 202; dados já no POST; segunda linha no POST repetido;
        // export sem a trilha ou com hash; resposta guardada em cache; job sem bean
        Sessao s = entrar(api);
        assertThat(job).isNotNull();

        Response aceito = pedir(api, s);

        assertThat(aceito.statusCode()).as(aceito.asString()).isEqualTo(202);
        String id = aceito.jsonPath().getString("id");
        assertThat(aceito.jsonPath().getMap("$")).containsOnlyKeys("id", "status", "requestedAt")
                .containsEntry("status", "PENDING");
        assertThat(pedido(api, s)).isEqualTo(id);
        Response pendente = ler(api, s.access(), id);
        assertThat(pendente.statusCode()).as(pendente.asString()).isEqualTo(200);
        assertThat(pendente.jsonPath().getMap("$")).containsOnlyKeys("id", "status", "requestedAt")
                .containsEntry("status", "PENDING");

        processo.process();

        Response pronto = ler(api, s.access(), id);
        assertThat(pronto.statusCode()).as(pronto.asString()).isEqualTo(200);
        assertThat(pronto.header("Cache-Control")).contains("no-store");
        assertThat(pronto.jsonPath().getMap("$"))
                .containsOnlyKeys("id", "status", "requestedAt", "completedAt", "expiresAt", "data")
                .containsEntry("status", "READY");
        assertThat(Instant.parse(pronto.jsonPath().getString("expiresAt")))
                .isEqualTo(Instant.parse(pronto.jsonPath().getString("completedAt")).plus(Duration.ofDays(7)));
        assertThat(pronto.jsonPath().getString("data.users[0].email")).isEqualTo(s.email());
        assertThat(pronto.jsonPath().getList("data.consents")).hasSize(2);
        assertThat(pronto.jsonPath().getList("data.refresh_tokens")).hasSize(1);
        assertThat(pronto.jsonPath().getList("data.audit_log.action", String.class))
                .contains("DATA_EXPORT_REQUESTED");
        String hashDaSenha = jdbc.queryForObject("select password_hash from users where id = ?", String.class,
                s.usuario());
        String hashDoRefresh = jdbc.queryForObject("select encode(token_hash, 'hex') from refresh_tokens "
                + "where user_id = ?", String.class, s.usuario());
        assertThat(pronto.asString()).doesNotContain(hashDaSenha, hashDoRefresh, "password_hash", "token_hash",
                "ip_hash", "$argon2");
        assertThat(jdbc.queryForList("select action from audit_log where actor_user_id = ? and entity_type = "
                + "'data_export' and ip_hash is not null", String.class, s.usuario()))
                .containsExactly("DATA_EXPORT_REQUESTED");
        assertThat(pedido(api, s)).as("depois de atendido, novo pedido").isNotEqualTo(id);
    }

    @Test
    void nao_deve_abrir_pedido_so_com_o_access_token(ApiClient api) {
        // prova: M-0034, token roubado não baixa os dados · mata: senha opcional ou não conferida; rota antiga sem corpo;
        // recusa que grava o pedido
        Sessao s = entrar(api);

        Response semCorpo = ApiClient.semContrato(api.porta()).requisicao()
                .header("Authorization", "Bearer " + s.access()).post(ROTA);
        ProblemaHttp.exige(semCorpo, 415, "unsupported-media-type", ROTA);
        Response errada = pedirCom(api, s, "test-senha-errada-123456");

        ProblemaHttp.exige(errada, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(errada)).isEqualTo(List.of("currentPassword"));
        assertThat(linhas(s.usuario())).isZero();
        assertThat(acoes(s.usuario())).containsExactly("DATA_EXPORT_DENIED");
    }

    @Test
    void nao_deve_revelar_o_pedido_pendente_a_quem_erra_a_senha(ApiClient api) {
        // prova: o GET só com bearer depende de não se saber o id · mata: devolver o pendente antes de conferir a senha
        Sessao s = entrar(api);
        String id = pedido(api, s);

        Response errada = pedirCom(api, s, "test-senha-errada-123456");

        ProblemaHttp.exige(errada, 400, "validation", ROTA);
        assertThat(errada.asString()).doesNotContain(id);
        assertThat(linhas(s.usuario())).isEqualTo(1);
    }

    @Test
    void deve_dividir_o_limite_de_erros_com_a_troca_de_senha_e_a_exclusao(ApiClient api) {
        // prova: um orçamento só de palpites por usuário, no Redis de verdade · mata: chave própria da exportação (10
        // palpites em vez de 5); erro que libera a contagem; sem limite
        Sessao s = entrar(api);
        for (int i = 0; i < 5; i++) {
            assertThat(pedirCom(api, s, "test-senha-errada-123456").statusCode()).as("erro %d", i + 1).isEqualTo(400);
        }

        Response bloqueado = pedir(api, s);
        ProblemaHttp.exige(bloqueado, 429, "rate-limited", ROTA);
        assertThat(bloqueado.header("Retry-After")).isNotBlank();
        Response troca = api.requisicao().header("Authorization", "Bearer " + s.access())
                .contentType("application/json").body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA,
                        "newPassword", "test-senha-nova-bloqueada-123")))
                .put("/api/v1/users/me/password");
        Response exclusao = api.requisicao().header("Authorization", "Bearer " + s.access())
                .contentType("application/json").body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)))
                .delete("/api/v1/users/me");

        assertThat(troca.statusCode()).as(troca.asString()).isEqualTo(429);
        assertThat(exclusao.statusCode()).as(exclusao.asString()).isEqualTo(429);
        assertThat(linhas(s.usuario())).isZero();
        assertThat(acoes(s.usuario())).filteredOn("DATA_EXPORT_DENIED"::equals).hasSize(5);
        assertThat(acoes(s.usuario())).filteredOn("DATA_EXPORT_BLOCKED"::equals).hasSize(1);
    }

    @Test
    void deve_zerar_a_contagem_quando_o_pedido_e_aceito(ApiClient api) {
        // prova: quem acerta não acumula erros · mata: reserva nunca liberada
        Sessao s = entrar(api);
        for (int rodada = 0; rodada < 2; rodada++) {
            for (int i = 0; i < 4; i++) {
                assertThat(pedirCom(api, s, "test-senha-errada-123456").statusCode()).isEqualTo(400);
            }
            pedido(api, s);
        }
    }

    @Test
    void deve_responder_404_ao_export_de_outro_usuario_antes_e_depois_de_pronto(ApiClient api) {
        // prova: itens (d) e (e) da matriz · mata: busca só pelo id; 403; export de B com dado de A
        Sessao ana = entrar(api);
        Sessao bia = entrar(api);
        String deAna = pedido(api, ana);

        ProblemaHttp.exige(ler(api, bia.access(), deAna), 404, "not-found", ROTA + "/" + deAna);
        processo.process();
        ProblemaHttp.exige(ler(api, bia.access(), deAna), 404, "not-found", ROTA + "/" + deAna);
        String inexistente = UUID.randomUUID().toString();
        ProblemaHttp.exige(ler(api, bia.access(), inexistente), 404, "not-found", ROTA + "/" + inexistente);

        String deBia = pedido(api, bia);
        assertThat(deBia).isNotEqualTo(deAna);
        processo.process();
        Response export = ler(api, bia.access(), deBia);
        assertThat(export.statusCode()).as(export.asString()).isEqualTo(200);
        assertThat(export.asString()).contains(bia.email())
                .doesNotContain(ana.email(), ana.usuario().toString(), deAna);
        assertThat(ler(api, ana.access(), deAna).jsonPath().getString("data.users[0].email")).isEqualTo(ana.email());
    }

    @Test
    void deve_parar_de_entregar_o_export_no_prazo_e_apaga_lo(ApiClient api) {
        // prova: D9, expira em 7 dias e sai do banco · mata: prazo não conferido na leitura; sem expurgo
        Sessao s = entrar(api);
        String id = pedido(api, s);
        processo.process();

        relogio.avancar(Duration.ofDays(7));
        String access = login(api, s.email());

        ProblemaHttp.exige(ler(api, access, id), 404, "not-found", ROTA + "/" + id);
        processo.process();
        assertThat(linhas(s.usuario())).isZero();
    }

    @Test
    void deve_trocar_o_export_anterior_pelo_novo_so_quando_o_novo_fica_pronto(ApiClient api) {
        // prova: uma cópia pronta por usuário, no banco de verdade · mata: exports convivendo; apagar no pedido; delete
        // sem o user_id (leva o de outro); delete só de READY (o FAILED fica)
        Sessao ana = entrar(api);
        Sessao bia = entrar(api);
        String deBia = pedido(api, bia);
        String primeiro = pedido(api, ana);
        processo.process();
        jdbc.update("insert into data_exports (id, user_id, status, requested_at, completed_at, expires_at) "
                + "values (?, ?, 'FAILED', ?, ?, ?)", UUID.randomUUID(), ana.usuario(),
                java.sql.Timestamp.from(relogio.instant()), java.sql.Timestamp.from(relogio.instant()),
                java.sql.Timestamp.from(relogio.instant().plus(Duration.ofDays(1))));

        String segundo = pedido(api, ana);
        assertThat(ler(api, ana.access(), primeiro).jsonPath().getString("status")).isEqualTo("READY");
        processo.process();

        ProblemaHttp.exige(ler(api, ana.access(), primeiro), 404, "not-found", ROTA + "/" + primeiro);
        assertThat(ler(api, ana.access(), segundo).jsonPath().getString("status")).isEqualTo("READY");
        assertThat(linhas(ana.usuario())).isEqualTo(1);
        assertThat(ler(api, bia.access(), deBia).jsonPath().getString("status")).isEqualTo("READY");
    }

    @ParameterizedTest
    @ValueSource(strings = {"update:new:new.status = 'READY'", "delete:old:true"})
    void deve_manter_o_export_anterior_quando_a_conclusao_nao_se_completa(String falha, ApiClient api) {
        // prova: concluir e apagar valem juntos ou nenhum · mata: apagar antes em transação própria (o anterior some
        // quando a gravação falha); engolir a falha do delete e deixar duas cópias prontas
        String[] partes = falha.split(":");
        Sessao s = entrar(api);
        String primeiro = pedido(api, s);
        processo.process();
        String segundo = pedido(api, s);
        String nome = "test_recusa_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("create function " + nome + "() returns trigger language plpgsql as "
                + "'begin raise exception ''test-recusa''; end'");
        try {
            jdbc.execute("create trigger " + nome + " before " + partes[0] + " on data_exports for each row when ("
                    + partes[1] + ".user_id = '" + s.usuario() + "' and " + partes[2] + ") execute function " + nome
                    + "()");

            processo.process();
        } finally {
            jdbc.execute("drop function " + nome + "() cascade");
        }

        assertThat(ler(api, s.access(), primeiro).jsonPath().getString("status")).isEqualTo("READY");
        assertThat(ler(api, s.access(), segundo).jsonPath().getString("status")).isEqualTo("FAILED");
    }

    @Test
    void deve_mostrar_o_pedido_que_falhou_sem_dados(ApiClient api) {
        // prova: a falha aparece para quem pediu · mata: FAILED virar 404 ou 500; data presente (mesmo nulo)
        Sessao s = entrar(api);
        String id = pedido(api, s);
        java.sql.Timestamp agora = java.sql.Timestamp.from(relogio.instant());
        java.sql.Timestamp prazo = java.sql.Timestamp.from(relogio.instant().plus(Duration.ofDays(1)));
        jdbc.update("update data_exports set status = 'FAILED', completed_at = ?, expires_at = ? where user_id = ?",
                agora, prazo, s.usuario());

        Response r = ler(api, s.access(), id);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getMap("$")).containsEntry("status", "FAILED").doesNotContainKey("data");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1", "0198a1b2-c3d4-7e5f-8a9b-zzzzzzzzzzzz"})
    void deve_recusar_com_400_o_id_que_nao_e_uuid(String id, ApiClient api) {
        // prova: nunca 500 no parâmetro de caminho · mata: UUID.fromString sem tratamento
        Sessao s = entrar(api);

        Response r = ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + s.access())
                .get(ROTA + "/" + id);

        ProblemaHttp.exige(r, 400, "validation", ROTA + "/" + id);
        assertThat(ProblemaHttp.campos(r)).isEqualTo(List.of("id"));
    }
}
