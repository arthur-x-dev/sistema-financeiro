package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ConsentRevokedCapturado;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** M-0013, consentimentos de ponta a ponta: aplicação e Postgres reais, contra o contrato. */
@E2ETest
@Import(ConsentRevokedCapturado.class)
@TestPropertySource(properties = Cadastros.PROPRIEDADE_VERSAO_DA_POLITICA)
@Tag("seguranca")
@Tag("lgpd")
class ConsentimentoE2E {

    private static final String ROTA = "/api/v1/users/me/consents";
    private static final String VERSAO = Cadastros.VERSAO_DA_POLITICA;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConsentRevokedCapturado eventos;

    private record Sessao(UUID usuario, String access) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), r.jsonPath().getString("accessToken"));
    }

    private static Response listar(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).get(ROTA);
    }

    private static Response conceder(ApiClient api, Sessao s, String finalidade, String versao) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).contentType("application/json")
                .body(Cadastros.json(Map.of("purpose", finalidade, "policyVersion", versao))).post(ROTA);
    }

    private static Response revogar(ApiClient api, Sessao s, String finalidade) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).delete(ROTA + "/" + finalidade);
    }

    private static Map<String, Object> situacao(Response lista, String finalidade) {
        List<Map<String, Object>> todas = lista.jsonPath().getList("consents");
        return todas.stream().filter(c -> finalidade.equals(c.get("purpose"))).findFirst().orElseThrow();
    }

    private List<Map<String, Object>> linhas(UUID usuario) {
        return jdbc.queryForList("select id, purpose, policy_version, granted_at, revoked_at, updated_at, version "
                + "from consents where user_id = ? order by purpose, granted_at, id", usuario);
    }

    private List<Map<String, Object>> linhasDe(UUID usuario, String finalidade) {
        return linhas(usuario).stream().filter(l -> finalidade.equals(l.get("purpose"))).toList();
    }

    private List<Map<String, Object>> trilha(UUID usuario) {
        return jdbc.queryForList("select action, entity_type, entity_id, ip_hash is not null as tem_ip, "
                + "details::text as detalhes from audit_log where actor_user_id = ? and action like 'CONSENT%' "
                + "order by id", usuario);
    }

    private static Map<?, ?> json(Object texto) {
        return JsonMapper.builder().build().readValue((String) texto, Map.class);
    }

    @Test
    void deve_conceder_revogar_e_conceder_de_novo_guardando_o_historico(ApiClient api) {
        // prova: o fluxo inteiro, idempotência, trilha e evento depois do commit · mata: linha nova no POST repetido;
        // apagar na revogação; reusar a linha revogada; evento antes do commit; rota sem gravar
        Sessao s = entrar(api);
        Response inicio = listar(api, s);
        assertThat(inicio.statusCode()).as(inicio.asString()).isEqualTo(200);
        assertThat(inicio.jsonPath().getString("currentPolicyVersion")).isEqualTo(VERSAO);
        assertThat(inicio.jsonPath().getList("consents.purpose", String.class))
                .containsExactly("TERMS", "DATA_PROCESSING", "BANK_SHARING");
        assertThat(inicio.jsonPath().getList("consents.status", String.class))
                .containsExactly("GRANTED", "GRANTED", "NOT_GRANTED");

        Response criado = conceder(api, s, "BANK_SHARING", VERSAO);
        assertThat(criado.statusCode()).as(criado.asString()).isEqualTo(201);
        Response repetido = conceder(api, s, "BANK_SHARING", VERSAO);
        assertThat(repetido.statusCode()).as(repetido.asString()).isEqualTo(200);
        assertThat(repetido.jsonPath().getString("grantedAt")).isEqualTo(criado.jsonPath().getString("grantedAt"));
        assertThat(situacao(listar(api, s), "BANK_SHARING").get("grantedAt"))
                .isEqualTo(criado.jsonPath().getString("grantedAt"));
        assertThat(linhasDe(s.usuario(), "BANK_SHARING")).hasSize(1);

        assertThat(revogar(api, s, "BANK_SHARING").statusCode()).isEqualTo(204);
        ProblemaHttp.exige(revogar(api, s, "BANK_SHARING"), 404, "not-found", ROTA + "/BANK_SHARING");
        Map<String, Object> revogado = situacao(listar(api, s), "BANK_SHARING");
        assertThat(revogado).containsEntry("status", "REVOKED").containsKey("revokedAt");
        List<Map<String, Object>> historico = linhasDe(s.usuario(), "BANK_SHARING");
        assertThat(historico).hasSize(1);
        assertThat(historico.get(0).get("revoked_at")).isNotNull();

        assertThat(conceder(api, s, "BANK_SHARING", VERSAO).statusCode()).isEqualTo(201);

        List<Map<String, Object>> depois = linhasDe(s.usuario(), "BANK_SHARING");
        assertThat(depois).hasSize(2);
        assertThat(depois.get(0)).isEqualTo(historico.get(0));
        assertThat(depois.get(1).get("revoked_at")).isNull();
        List<Map<String, Object>> auditoria = trilha(s.usuario());
        assertThat(auditoria).extracting(a -> a.get("action"))
                .containsExactly("CONSENT_GRANTED", "CONSENT_REVOKED", "CONSENT_GRANTED");
        assertThat(auditoria).allSatisfy(a -> {
            assertThat(a.get("entity_type")).isEqualTo("consent");
            assertThat(a.get("tem_ip")).isEqualTo(true);
            assertThat(json(a.get("detalhes")))
                    .isEqualTo(Map.of("purpose", "BANK_SHARING", "policyVersion", VERSAO));
        });
        assertThat(auditoria.get(1).get("entity_id")).isEqualTo(depois.get(0).get("id"));
        assertThat(eventos.entregasDe(s.usuario())).singleElement().satisfies(e -> {
            assertThat(e.evento().purpose()).isEqualTo("BANK_SHARING");
            assertThat(e.revogacaoVisivelNoBanco()).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"TERMS", "DATA_PROCESSING"})
    void deve_recusar_com_409_a_revogacao_do_que_e_condicao_da_conta(String finalidade, ApiClient api) {
        // prova: a conta não fica sem o consentimento obrigatório · mata: revogar e deixar a conta no limbo
        Sessao s = entrar(api);
        List<Map<String, Object>> antes = linhas(s.usuario());

        ProblemaHttp.exige(revogar(api, s, finalidade), 409, "conflict", ROTA + "/" + finalidade);

        assertThat(linhas(s.usuario())).isEqualTo(antes);
        assertThat(eventos.entregasDe(s.usuario())).isEmpty();
    }

    @Test
    void deve_substituir_o_consentimento_de_politica_antiga_sem_publicar_revogacao(ApiClient api) {
        // prova: aceitar a política nova mantém a antiga no histórico · mata: reescrever policy_version; dois vigentes;
        // evento de revogação na troca de versão
        Sessao s = entrar(api);
        jdbc.update("update consents set policy_version = 'test-politica-antiga' where user_id = ?", s.usuario());

        Response r = conceder(api, s, "TERMS", VERSAO);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        List<Map<String, Object>> termos = linhasDe(s.usuario(), "TERMS");
        assertThat(termos).hasSize(2);
        assertThat(termos.get(0).get("policy_version")).isEqualTo("test-politica-antiga");
        assertThat(termos.get(0).get("revoked_at")).isEqualTo(termos.get(1).get("granted_at"));
        assertThat(termos.get(1).get("policy_version")).isEqualTo(VERSAO);
        assertThat(termos.get(1).get("revoked_at")).isNull();
        assertThat(eventos.entregasDe(s.usuario())).isEmpty();
    }

    @Test
    void deve_recusar_com_409_a_versao_que_nao_e_a_vigente_sem_gravar(ApiClient api) {
        // prova: quem mostrou um texto velho precisa mostrar o novo · mata: gravar assim mesmo
        Sessao s = entrar(api);
        List<Map<String, Object>> antes = linhas(s.usuario());

        ProblemaHttp.exige(conceder(api, s, "BANK_SHARING", "test-politica-antiga"), 409, "conflict", ROTA);

        assertThat(linhas(s.usuario())).isEqualTo(antes);
    }

    @Test
    void deve_isolar_os_consentimentos_de_cada_usuario(ApiClient api) {
        // prova: não há como alcançar o consentimento de outro · mata: busca ou revogação sem o user_id
        Sessao ana = entrar(api);
        Sessao bia = entrar(api);
        assertThat(conceder(api, bia, "BANK_SHARING", VERSAO).statusCode()).isEqualTo(201);
        List<Map<String, Object>> deBia = linhas(bia.usuario());

        assertThat(situacao(listar(api, ana), "BANK_SHARING")).containsEntry("status", "NOT_GRANTED");
        ProblemaHttp.exige(revogar(api, ana, "BANK_SHARING"), 404, "not-found", ROTA + "/BANK_SHARING");
        Response comId = ApiClient.semContrato(api.porta()).requisicao()
                .header("Authorization", "Bearer " + ana.access()).contentType("application/json")
                .body(Cadastros.json(Map.of("purpose", "BANK_SHARING", "policyVersion", VERSAO, "userId",
                        bia.usuario().toString())))
                .post(ROTA);
        ProblemaHttp.exige(comId, 400, "validation", ROTA);

        assertThat(linhas(bia.usuario())).isEqualTo(deBia);
        assertThat(conceder(api, ana, "BANK_SHARING", VERSAO).statusCode()).isEqualTo(201);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"test-politica-v7\\u0000\"}",
        "{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"\\ud800\"}",
        "{\"purpose\":\"BANK_SHARING\\u0000\",\"policyVersion\":\"test-politica-v7\"}",
        "{\"purpose\":2,\"policyVersion\":\"test-politica-v7\"}", "{\"purpose\\u0000\":\"x\"}"})
    void deve_responder_4xx_e_nunca_500_ao_corpo_hostil_sem_gravar(String corpo, ApiClient api) {
        // prova: o que o Postgres recusaria não chega lá · mata: 500 no U+0000; enum pelo número
        Sessao s = entrar(api);
        List<Map<String, Object>> antes = linhas(s.usuario());

        Response r = ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + s.access())
                .contentType("application/json").body(corpo).post(ROTA);

        assertThat(r.statusCode()).as(r.asString()).isIn(400, 409);
        assertThat(r.contentType()).startsWith("application/problem+json");
        assertThat(linhas(s.usuario())).isEqualTo(antes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bank_sharing", "MARKETING", "BANK_SHARING%20"})
    void deve_recusar_a_finalidade_invalida_do_caminho_sem_500(String finalidade, ApiClient api) {
        // prova: nunca 500 na aplicação real, atrás do firewall do Spring e do Tomcat · mata: valueOf sem tratar; a
        // conversão que apara o espaço. O %00 fica de fora: o Tomcat o recusa antes da aplicação, e o corpo dessa
        // recusa é provado no ErroForaDoDispatcherIT
        Sessao s = entrar(api);

        Response r = ApiClient.semContrato(api.porta()).requisicao().urlEncodingEnabled(false)
                .header("Authorization", "Bearer " + s.access()).delete(ROTA + "/" + finalidade);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
        assertThat(r.contentType()).startsWith("application/problem+json");
    }
}
