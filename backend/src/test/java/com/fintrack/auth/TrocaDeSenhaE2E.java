package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0012, a troca de senha de ponta a ponta: aplicação, Postgres e Redis reais, contra o contrato. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class TrocaDeSenhaE2E {

    private static final String ROTA = "/api/v1/users/me/password";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String NOVA = "test-senha-nova-de-teste-123";
    private static final String ERRADA = "test-senha-errada-de-teste-9";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private record Conta(UUID id, String email) {
    }

    private record Sessao(String access, String refresh) {
    }

    private static Response postar(ApiClient api, String rota, Map<String, Object> corpo) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(corpo)).post(rota);
    }

    private static Conta cadastrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response r = postar(api, Cadastros.ROTA, Cadastros.corpo(email));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Conta(UUID.fromString(r.jsonPath().getString("id")), email);
    }

    private static String refreshDe(Response r) {
        String cookie = r.header("Set-Cookie");
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private static Response login(ApiClient api, Conta conta, String senha) {
        return postar(api, LOGIN, Map.of("email", conta.email(), "password", senha));
    }

    private static Sessao sessao(ApiClient api, Conta conta) {
        Response r = login(api, conta, Cadastros.SENHA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Sessao(r.jsonPath().getString("accessToken"), refreshDe(r));
    }

    private static Response trocar(ApiClient api, String access, String atual, String nova) {
        return api.requisicao().header("Authorization", "Bearer " + access).contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", atual, "newPassword", nova))).put(ROTA);
    }

    private static Response renovar(ApiClient api, String refresh) {
        return api.requisicao().header("Cookie", "fintrack_rt=" + refresh).post(REFRESH);
    }

    private static int eu(ApiClient api, String access) {
        return api.requisicao().header("Authorization", "Bearer " + access).get("/api/v1/users/me").statusCode();
    }

    private int vivas(UUID usuario) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, usuario);
    }

    private int auditadas(UUID usuario, String acao) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and entity_id = ?", Integer.class,
                acao, usuario);
    }

    private Map<String, Object> linha(java.util.UUID id) {
        Map<String, Object> linha = jdbc.queryForMap("select * from users where id = ?", id);
        // java.sql.Array só é igual a si mesmo, e o toString() dele muda quando o driver passa a ler em binário:
        // o texto tem de vir do servidor
        linha.put("roles", jdbc.queryForObject("select roles::text from users where id = ?", String.class, id));
        return linha;
    }

    @Test
    void deve_trocar_a_senha_derrubar_as_sessoes_antigas_e_entregar_uma_nova(ApiClient api, CapturedOutput log) {
        // prova: D8 na aplicação real · mata: não encerrar; encerrar as de outra pessoa; devolver a sessão velha;
        // link de redefinição vivo; senha no log ou na trilha
        Conta conta = cadastrar(api);
        Conta outra = cadastrar(api);
        Sessao aqui = sessao(api, conta);
        Sessao la = sessao(api, conta);
        Sessao alheia = sessao(api, outra);
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at, used_at) "
                + "values (?, ?, sha256(?), '2030-01-01T00:00:00Z', null)", UUID.randomUUID(), conta.id(),
                ("test-link-" + conta.id()).getBytes(StandardCharsets.UTF_8));

        Response r = trocar(api, aqui.access(), Cadastros.SENHA, NOVA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("Set-Cookie")).startsWith("fintrack_rt=").contains("Path=/api/v1/auth", "HttpOnly");
        String novoRefresh = refreshDe(r);
        String novoAccess = r.jsonPath().getString("accessToken");
        assertThat(vivas(conta.id())).isEqualTo(1);
        ProblemaHttp.exige(renovar(api, aqui.refresh()), 401, "unauthenticated", REFRESH);
        ProblemaHttp.exige(renovar(api, la.refresh()), 401, "unauthenticated", REFRESH);
        assertThat(eu(api, novoAccess)).isEqualTo(200);
        assertThat(renovar(api, novoRefresh).statusCode()).isEqualTo(200);
        assertThat(renovar(api, alheia.refresh()).statusCode()).isEqualTo(200);
        // D8: o access token já emitido vale até expirar
        assertThat(eu(api, la.access())).isEqualTo(200);
        assertThat(login(api, conta, Cadastros.SENHA).statusCode()).isEqualTo(401);
        assertThat(login(api, conta, NOVA).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from password_reset_tokens where user_id = ? "
                + "and used_at is null", Integer.class, conta.id())).isZero();
        assertThat(postar(api, "/api/v1/auth/password/reset",
                Map.of("token", "test-link-" + conta.id(), "password", ERRADA)).statusCode()).isEqualTo(400);
        assertThat(auditadas(conta.id(), "PASSWORD_CHANGED")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log t where t::text like ? or t::text like ?",
                Integer.class, "%" + NOVA + "%", "%" + Cadastros.SENHA + "%")).isZero();
        assertThat(log.getAll()).doesNotContain(NOVA).doesNotContain(Cadastros.SENHA).doesNotContain(novoRefresh)
                .doesNotContain("$argon2");
    }

    @Test
    void deve_bloquear_a_troca_depois_de_5_senhas_erradas_sem_trancar_o_login_do_dono(ApiClient api) {
        // prova: quem roubou o access token não adivinha a senha nem trava o login · mata: sem limite; chave igual à do
        // login; contar e nunca liberar; 401 na senha errada
        Conta conta = cadastrar(api);
        Sessao s = sessao(api, conta);
        for (int i = 0; i < 5; i++) {
            Response errada = trocar(api, s.access(), ERRADA, NOVA);
            ProblemaHttp.exige(errada, 400, "validation", ROTA);
            assertThat(ProblemaHttp.campos(errada)).containsExactly("currentPassword");
        }

        Response bloqueada = trocar(api, s.access(), Cadastros.SENHA, NOVA);

        ProblemaHttp.exige(bloqueada, 429, "rate-limited", ROTA);
        assertThat(Long.parseLong(bloqueada.header("Retry-After"))).isBetween(1L, 60L);
        assertThat(auditadas(conta.id(), "PASSWORD_CHANGE_FAILED")).isEqualTo(5);
        assertThat(auditadas(conta.id(), "PASSWORD_CHANGE_BLOCKED")).isEqualTo(1);
        assertThat(login(api, conta, Cadastros.SENHA).statusCode()).isEqualTo(200);
        assertThat(vivas(conta.id())).isEqualTo(2);

        relogio.avancar(Duration.ofSeconds(61));

        assertThat(trocar(api, s.access(), Cadastros.SENHA, NOVA).statusCode()).isEqualTo(200);
        String depois = login(api, conta, NOVA).jsonPath().getString("accessToken");
        // o sucesso zerou a contagem: mais uma errada não bloqueia
        ProblemaHttp.exige(trocar(api, depois, ERRADA, Cadastros.SENHA), 400, "validation", ROTA);
        assertThat(trocar(api, depois, NOVA, Cadastros.SENHA).statusCode()).isEqualTo(200);
    }

    @Test
    void deve_nao_mudar_nada_quando_a_senha_atual_esta_errada(ApiClient api) {
        // prova: a recusa não tem efeito · mata: encerrar sessões ou invalidar link antes de conferir
        Conta conta = cadastrar(api);
        Sessao s = sessao(api, conta);
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at, used_at) "
                + "values (?, ?, sha256(?), '2030-01-01T00:00:00Z', null)", UUID.randomUUID(), conta.id(),
                ("test-link-" + conta.id()).getBytes(StandardCharsets.UTF_8));
        Map<String, Object> antes = linha(conta.id());

        Response r = trocar(api, s.access(), ERRADA, NOVA);

        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.header("Set-Cookie")).isNull();
        assertThat(linha(conta.id())).isEqualTo(antes);
        assertThat(vivas(conta.id())).isEqualTo(1);
        assertThat(jdbc.queryForList("select id from password_reset_tokens where user_id = ? and used_at is null",
                conta.id())).hasSize(1);
        assertThat(renovar(api, s.refresh()).statusCode()).isEqualTo(200);
        assertThat(List.of(auditadas(conta.id(), "PASSWORD_CHANGED"), auditadas(conta.id(), "PASSWORD_CHANGE_FAILED")))
                .containsExactly(0, 1);
    }

    @Test
    void deve_responder_401_sem_bearer_na_aplicacao_real(ApiClient api) {
        // prova: rota protegida · mata: PUT público
        Response r = ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA, "newPassword", NOVA))).put(ROTA);

        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
    }
}
