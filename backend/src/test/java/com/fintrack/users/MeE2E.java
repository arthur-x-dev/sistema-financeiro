package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.users.application.port.in.FindProfile;
import io.restassured.response.Response;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0029, a primeira rota {@code USER} de ponta a ponta: aplicação e Postgres reais, o contrato
 * {@code docs/artifacts/api.yml}, usuário que deixa de valer, quantas consultas cada pedido faz e o que vai ao log.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class MeE2E {

    private static final String ROTA = "/api/v1/users/me";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FindProfile perfis;

    private record Sessao(UUID usuario, String email, String access, String refresh) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        String cookie = r.header("Set-Cookie");
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), email, r.jsonPath().getString("accessToken"),
                cookie.substring("fintrack_rt=".length(), cookie.indexOf(';')));
    }

    private static Response eu(ApiClient api, String access) {
        return api.requisicao().header("Authorization", "Bearer " + access).get(ROTA);
    }

    /** Os SQL que a aplicação manda pelo {@code JdbcTemplate} enquanto {@code pedido} roda. */
    private static List<String> consultas(Runnable pedido) {
        Logger logger = (Logger) LoggerFactory.getLogger(JdbcTemplate.class);
        Level antes = logger.getLevel();
        ListAppender<ILoggingEvent> captura = new ListAppender<>();
        captura.start();
        logger.addAppender(captura);
        logger.setLevel(Level.DEBUG);
        try {
            pedido.run();
        } finally {
            logger.setLevel(antes);
            logger.detachAppender(captura);
        }
        return captura.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.startsWith("Executing prepared SQL statement ["))
                .map(m -> m.toLowerCase(Locale.ROOT)).toList();
    }

    @Test
    void deve_devolver_o_proprio_perfil_quando_o_access_token_do_login_vai_no_bearer(ApiClient api) {
        // prova: login e validação combinam na aplicação real; cada um só vê a si mesmo · mata: chave ou relógio
        // diferentes da emissão; id trocado
        Sessao ana = entrar(api);
        Sessao bia = entrar(api);

        Response r = eu(api, ana.access());

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.header("Set-Cookie")).isNull();
        assertThat(r.jsonPath().getMap("$")).containsOnlyKeys("id", "email", "displayName", "roles", "locale",
                "timezone");
        assertThat(r.jsonPath().getString("id")).isEqualTo(ana.usuario().toString());
        assertThat(r.jsonPath().getString("email")).isEqualTo(ana.email());
        assertThat(r.jsonPath().getString("timezone")).isEqualTo("America/Sao_Paulo");
        assertThat(r.asString()).doesNotContain("argon2").doesNotContain(Cadastros.SENHA);
        assertThat(eu(api, bia.access()).jsonPath().getString("id")).isEqualTo(bia.usuario().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = now()"})
    void deve_responder_401_com_o_mesmo_token_quando_o_usuario_deixa_de_valer(String mudanca, ApiClient api) {
        // prova: bloqueio e exclusão valem no pedido seguinte, sem cache · mata: confiar só no token; olhar só o status
        Sessao s = entrar(api);
        assertThat(eu(api, s.access()).statusCode()).isEqualTo(200);

        jdbc.update("update users set " + mudanca + " where id = ?", s.usuario());

        Response r = eu(ApiClient.semContrato(api.porta()), s.access());
        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");

        jdbc.update("update users set status = 'ACTIVE', deleted_at = null where id = ?", s.usuario());
        assertThat(eu(api, s.access()).statusCode()).as("reativado, o token volta a valer").isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = now()"})
    void deve_nao_achar_o_perfil_quando_o_usuario_deixa_de_valer(String mudanca, ApiClient api) {
        // prova: a leitura do perfil filtra por si, para quem deixa de valer entre a autenticação e ela · mata:
        // buscarPerfil sem status ou sem deleted_at (pela rota, a autenticação barra antes e esconde o defeito)
        Sessao s = entrar(api);
        assertThat(perfis.find(s.usuario())).isPresent();

        jdbc.update("update users set " + mudanca + " where id = ?", s.usuario());

        assertThat(perfis.find(s.usuario())).isEmpty();
    }

    @Test
    void deve_usar_os_papeis_do_banco_quando_mudaram_depois_do_login(ApiClient api) {
        // prova: a resposta reflete o papel de agora · mata: ecoar os papéis do token
        Sessao s = entrar(api);
        jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = ?", s.usuario());

        assertThat(eu(api, s.access()).jsonPath().getList("roles", String.class))
                .containsExactlyInAnyOrder("USER", "ADMIN");
    }

    @Test
    void deve_ler_o_usuario_uma_vez_para_autenticar_quando_o_bearer_vale(ApiClient api) {
        // prova: «uma leitura do usuário por requisição»; /users/me faz mais uma, a do perfil. M-0009: antes dela, uma
        // consulta da revogação pela PK (o Redis que diz «não está» é confirmado no Postgres) · mata: filtro duas vezes;
        // leitura por autoridade; perfil lido duas vezes; confiar no Redis; ler o usuário antes da revogação
        Sessao s = entrar(api);
        ApiClient cru = ApiClient.semContrato(api.porta());

        List<String> semRecurso = consultas(() -> assertThat(cru.requisicao()
                .header("Authorization", "Bearer " + s.access()).get("/api/v1/rota-que-nao-existe").statusCode())
                        .isEqualTo(404));
        List<String> perfil = consultas(() -> assertThat(eu(api, s.access()).statusCode()).isEqualTo(200));

        assertThat(semRecurso).hasSize(2);
        assertThat(semRecurso.get(0)).contains("revoked_access_tokens");
        assertThat(semRecurso.get(1)).contains("from users");
        assertThat(perfil).hasSize(3);
        assertThat(perfil.get(0)).contains("revoked_access_tokens");
        assertThat(perfil.subList(1, 3)).allSatisfy(sql -> assertThat(sql).contains("from users"));
    }

    @Test
    void deve_nao_consultar_o_banco_quando_a_rota_e_publica_ou_o_token_nao_vale(ApiClient api) {
        // prova: rota pública não lê nada, mesmo com bearer bom; forjado também não · mata: autenticar antes de olhar a
        // rota; ler o sub antes de conferir a assinatura
        Sessao s = entrar(api);
        ApiClient cru = ApiClient.semContrato(api.porta());

        List<String> publica = consultas(() -> {
            assertThat(cru.requisicao().header("Authorization", "Bearer " + s.access())
                    .post("/api/v1/auth/refresh").statusCode()).isEqualTo(401);
            assertThat(cru.requisicao().header("Authorization", "Bearer " + s.access())
                    .contentType("application/json").body("{}").post("/api/v1/auth/password/reset").statusCode())
                            .isEqualTo(400);
        });
        List<String> forjado = consultas(() -> assertThat(
                eu(cru, s.access().substring(0, s.access().length() - 4) + "AAAA").statusCode()).isEqualTo(401));

        assertThat(publica).isEmpty();
        assertThat(forjado).isEmpty();
    }

    @Test
    void deve_renovar_e_entrar_de_novo_quando_o_front_manda_um_bearer_velho_nas_rotas_publicas(ApiClient api) {
        // prova: um token morto no cabeçalho não prende o usuário fora · mata: 401 do filtro no refresh e no login
        Sessao s = entrar(api);
        ApiClient cru = ApiClient.semContrato(api.porta());

        Response renovado = cru.requisicao().header("Authorization", "Bearer test-token.velho.morto")
                .header("Cookie", "fintrack_rt=" + s.refresh()).post("/api/v1/auth/refresh");
        Response denovo = cru.requisicao().header("Authorization", "Bearer test-token.velho.morto")
                .contentType("application/json")
                .body(Cadastros.json(Map.of("email", s.email(), "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login");

        assertThat(renovado.statusCode()).as(renovado.asString()).isEqualTo(200);
        assertThat(denovo.statusCode()).as(denovo.asString()).isEqualTo(200);
        assertThat(eu(api, renovado.jsonPath().getString("accessToken")).statusCode()).isEqualTo(200);
    }

    @Test
    void deve_manter_o_token_fora_do_log_quando_aceita_e_quando_recusa(ApiClient api, CapturedOutput saida) {
        // prova: nada do token no log · mata: LOG com o cabeçalho ou com a exceção do parser que o cita
        Sessao s = entrar(api);
        ApiClient cru = ApiClient.semContrato(api.porta());
        String adulterado = s.access().substring(0, s.access().length() - 4) + "AAAA";
        String lixo = "dGVzdC1saXhvLXF1ZS1uYW8tZS1qd3Q.dGVzdC1jb3Jwbw.dGVzdC1hc3NpbmF0dXJh";

        assertThat(eu(api, s.access()).statusCode()).isEqualTo(200);
        assertThat(eu(cru, adulterado).statusCode()).isEqualTo(401);
        assertThat(eu(cru, lixo).statusCode()).isEqualTo(401);

        String[] partes = s.access().split("\\.");
        assertThat(saida.getAll()).doesNotContain(partes[1]).doesNotContain(partes[2])
                .doesNotContain("dGVzdC1jb3Jwbw").doesNotContain("dGVzdC1hc3NpbmF0dXJh");
    }
}
