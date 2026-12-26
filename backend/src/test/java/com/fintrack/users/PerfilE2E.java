package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** M-0012, editar o perfil de ponta a ponta: aplicação e Postgres reais, contra o contrato. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class PerfilE2E {

    private static final String ROTA = "/api/v1/users/me";

    @Autowired
    JdbcTemplate jdbc;

    private record Sessao(UUID usuario, String email, String access) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), email, r.jsonPath().getString("accessToken"));
    }

    private static Response eu(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).get(ROTA);
    }

    private static Response editar(ApiClient api, Sessao s, String etag, Map<String, Object> corpo) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).header("If-Match", etag)
                .contentType("application/json").body(Cadastros.json(corpo)).patch(ROTA);
    }

    private static Response cru(ApiClient api, Sessao s, String etag, String corpo) {
        return ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + s.access())
                .header("If-Match", etag).contentType("application/json").body(corpo).patch(ROTA);
    }

    private Map<String, Object> linha(UUID id) {
        Map<String, Object> linha = jdbc.queryForMap("select * from users where id = ?", id);
        // java.sql.Array só é igual a si mesmo, e o toString() dele muda quando o driver passa a ler em binário:
        // o texto tem de vir do servidor
        linha.put("roles", jdbc.queryForObject("select roles::text from users where id = ?", String.class, id));
        return linha;
    }

    @Test
    void deve_editar_com_a_etag_do_get_e_recusar_a_etag_velha_com_409(ApiClient api, CapturedOutput log)
            throws Exception {
        // prova: o fluxo inteiro, o lock e a trilha · mata: sem ETag; versão não sobe; gravar por cima; auditar valores;
        // nome no log
        Sessao s = entrar(api);
        Sessao outra = entrar(api);
        Map<String, Object> intacta = linha(outra.usuario());
        Response antes = eu(api, s);
        String etag = antes.header("ETag");
        assertThat(etag).isEqualTo("\"0\"");

        Response r = editar(api, s, etag, Map.of("displayName", "  Teste Zuleica  ", "timezone", "America/Recife"));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        assertThat(r.jsonPath().getString("displayName")).isEqualTo("Teste Zuleica");
        assertThat(r.jsonPath().getString("timezone")).isEqualTo("America/Recife");
        assertThat(r.jsonPath().getString("locale")).isEqualTo("pt-BR");
        Response depois = eu(api, s);
        assertThat(depois.header("ETag")).isEqualTo("\"1\"");
        assertThat(depois.asString()).isEqualTo(r.asString());
        assertThat(linha(s.usuario()).get("version")).isEqualTo(1L);

        Response velha = editar(api, s, etag, Map.of("displayName", "Teste Outra"));

        ProblemaHttp.exige(velha, 409, "conflict", ROTA);
        assertThat(linha(s.usuario()).get("display_name")).isEqualTo("Teste Zuleica");
        assertThat(linha(outra.usuario())).isEqualTo(intacta);
        List<Map<String, Object>> trilha = jdbc.queryForList(
                "select actor_user_id, details::text as detalhes from audit_log where action = 'PROFILE_UPDATED' "
                        + "and entity_id = ?", s.usuario());
        assertThat(trilha).hasSize(1);
        assertThat(trilha.get(0).get("actor_user_id")).isEqualTo(s.usuario());
        assertThat(JsonMapper.builder().build().readValue((String) trilha.get(0).get("detalhes"), Map.class))
                .isEqualTo(Map.of("fields", List.of("displayName", "timezone")));
        assertThat(log.getAll()).doesNotContain("Zuleica");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"roles\": [\"ADMIN\"]", "\"status\": \"LOCKED\"", "\"id\": \"0198a1b2-c3d4-7e5f-8a9b-000000000001\"",
        "\"version\": 9", "\"email\": \"test-outro@exemplo.com\""})
    void deve_barrar_o_mass_assignment_sem_gravar_nada(String campo, ApiClient api) {
        // prova: M5 na aplicação real · mata: ignorar o campo e gravar o resto
        Sessao s = entrar(api);
        Map<String, Object> antes = linha(s.usuario());

        Response r = cru(api, s, "\"0\"", "{\"displayName\": \"Teste Nova\", " + campo + "}");

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(linha(s.usuario())).isEqualTo(antes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"displayName\":\"Ana\\u0000\"}", "{\"displayName\":\"Ana\\ud800\"}",
        "{\"timezone\":\"America/Recife\\u0000\"}", "{\"locale\":\"pt-BR\\u0000\"}", "{\"display\\u0000Name\":\"x\"}"})
    void deve_recusar_unicode_hostil_com_400_e_nunca_500(String corpo, ApiClient api) {
        // prova: o que o Postgres recusaria não chega lá · mata: 500 no U+0000 e no surrogate solto
        Sessao s = entrar(api);

        Response r = cru(api, s, "\"0\"", corpo);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
        assertThat(r.contentType()).startsWith("application/problem+json");
        assertThat(linha(s.usuario()).get("version")).isEqualTo(0L);
    }

    @Test
    void deve_exigir_o_If_Match_e_o_bearer_na_aplicacao_real(ApiClient api) {
        // prova: rota protegida e condicional · mata: gravar sem If-Match; PATCH público
        Sessao s = entrar(api);
        ApiClient semContrato = ApiClient.semContrato(api.porta());

        Response semEtag = semContrato.requisicao().header("Authorization", "Bearer " + s.access())
                .contentType("application/json").body("{\"displayName\":\"Teste Nova\"}").patch(ROTA);
        Response semBearer = semContrato.requisicao().header("If-Match", "\"0\"").contentType("application/json")
                .body("{\"displayName\":\"Teste Nova\"}").patch(ROTA);

        ProblemaHttp.exige(semEtag, 400, "validation", ROTA);
        ProblemaHttp.exige(semBearer, 401, "unauthenticated", ROTA);
        assertThat(linha(s.usuario()).get("version")).isEqualTo(0L);
    }

    @Test
    void deve_manter_a_sessao_e_o_login_depois_de_editar(ApiClient api) {
        // prova: editar o perfil não derruba ninguém · mata: revogar sessão na edição
        Sessao s = entrar(api);
        assertThat(editar(api, s, "\"0\"", Map.of("displayName", "Teste Nova")).statusCode()).isEqualTo(200);

        assertThat(eu(api, s).statusCode()).isEqualTo(200);
        assertThat(api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", s.email(), "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login").statusCode()).isEqualTo(200);
    }
}
