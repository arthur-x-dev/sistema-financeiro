package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.JwtForge;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HexFormat;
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

/**
 * M-0008, o refresh de ponta a ponta (E2E 2: reuso de refresh revogado): aplicação real, Postgres real e o contrato
 * {@code docs/artifacts/api.yml}. Rotação, família revogada apesar do 401, validade, usuário não ativo, trilha e log.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class RefreshE2E {

    private static final String ROTA = "/api/v1/auth/refresh";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private record Sessao(UUID usuario, String email, String refresh) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), email, login(api, email));
    }

    private static String login(ApiClient api, String email) {
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return refreshDe(r);
    }

    private static Response renovar(ApiClient api, String refresh) {
        return api.requisicao().header("Cookie", "fintrack_rt=" + refresh).post(ROTA);
    }

    private static String renovado(ApiClient api, String refresh) {
        Response r = renovar(api, refresh);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return refreshDe(r);
    }

    private static String refreshDe(Response r) {
        String cookie = r.header("Set-Cookie");
        assertThat(cookie).startsWith("fintrack_rt=");
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private static byte[] sha256(String texto) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    private static Instant instante(Object valor) {
        return valor instanceof java.sql.Timestamp t ? t.toInstant() : ((OffsetDateTime) valor).toInstant();
    }

    private Map<String, Object> linha(String refresh) throws Exception {
        return jdbc.queryForMap("select * from refresh_tokens where token_hash = ?", (Object) sha256(refresh));
    }

    private int linhas(UUID usuario) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Integer.class, usuario);
    }

    private int vivas(Object familia) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where family_id = ? and revoked_at is null",
                Integer.class, familia);
    }

    private void nadaConsumido(String refresh) throws Exception {
        Map<String, Object> l = linha(refresh);
        assertThat(l.get("used_at")).isNull();
        assertThat(l.get("revoked_at")).isNull();
    }

    @Test
    void deve_trocar_o_refresh_por_outro_da_mesma_familia_e_um_access_novo_quando_o_cookie_vale(ApiClient api)
            throws Exception {
        // prova: rotação no banco e na resposta · mata: não marcar o uso; família nova; sem parent_id; token em claro
        Sessao s = entrar(api);
        Instant antes = relogio.instant();

        Response r = renovar(api, s.refresh());

        Instant depois = relogio.instant();
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.jsonPath().getMap("$").keySet())
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn");
        assertThat(r.jsonPath().getInt("expiresIn")).isEqualTo(900);
        String novo = refreshDe(r);
        assertThat(novo).isNotEqualTo(s.refresh());
        assertThat(r.asString()).doesNotContain(novo).doesNotContain(s.refresh());
        assertThat(r.header("Set-Cookie")).contains("Max-Age=1209600", "Path=/api/v1/auth", "HttpOnly", "Secure",
                "SameSite=Strict");
        String jwt = r.jsonPath().getString("accessToken");
        assertThat(JwtForge.verificaEs256(ChaveJwtDeTeste.PAR, jwt)).isTrue();
        Map<?, ?> claims = ChaveJwtDeTeste.claims(jwt);
        assertThat(claims.get("sub")).isEqualTo(s.usuario().toString());
        assertThat(claims.get("roles")).isEqualTo(List.of("USER"));
        Map<String, Object> usado = linha(s.refresh());
        Map<String, Object> sucessor = linha(novo);
        assertThat(instante(usado.get("used_at"))).isAfter(antes).isBefore(depois);
        assertThat(usado.get("revoked_at")).isNotNull();
        assertThat(usado.get("revoked_reason")).isEqualTo("ROTATED");
        assertThat(sucessor.get("family_id")).isEqualTo(usado.get("family_id"));
        assertThat(sucessor.get("parent_id")).isEqualTo(usado.get("id"));
        assertThat(sucessor.get("user_id")).isEqualTo(s.usuario());
        assertThat(sucessor.get("used_at")).isNull();
        assertThat(sucessor.get("revoked_at")).isNull();
        assertThat(Duration.between(instante(sucessor.get("created_at")), instante(sucessor.get("expires_at"))))
                .isEqualTo(Duration.ofDays(14));
        assertThat(linhas(s.usuario())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens t where t::text like ?", Integer.class,
                "%" + novo + "%")).isZero();
    }

    @Test
    void deve_revogar_a_familia_inteira_e_so_ela_quando_um_refresh_ja_usado_volta(ApiClient api) throws Exception {
        // prova: E2E 2; a revogação fica apesar do 401 · mata: rollback da revogação; revogar só o token; revogar todas
        // as sessões do usuário
        Sessao s = entrar(api);
        String outraSessao = login(api, s.email());
        String segundo = renovado(api, s.refresh());
        String terceiro = renovado(api, segundo);
        Object familia = linha(s.refresh()).get("family_id");

        Response reuso = renovar(api, s.refresh());

        ProblemaHttp.exige(reuso, 401, "token-reused", ROTA);
        assertThat(reuso.header("Set-Cookie")).isNull();
        assertThat(vivas(familia)).isZero();
        assertThat(linha(terceiro).get("revoked_reason")).isEqualTo("REUSE_DETECTED");
        assertThat(linha(s.refresh()).get("revoked_reason")).isEqualTo("ROTATED");
        ProblemaHttp.exige(renovar(api, terceiro), 401, "unauthenticated", ROTA);
        ProblemaHttp.exige(renovar(api, segundo), 401, "token-reused", ROTA);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where family_id = ?", Integer.class,
                familia)).isEqualTo(3);
        renovado(api, outraSessao);
    }

    @Test
    void deve_auditar_o_reuso_uma_vez_e_sem_token_hash_nem_email_quando_o_token_volta_de_novo(ApiClient api)
            throws Exception {
        // prova: uma linha por família, sem dado sensível; o desconhecido e o que vale não deixam linha · mata: não
        // auditar; auditar a cada repetição; token, hash ou e-mail nos detalhes
        Sessao s = entrar(api);
        String correlacao = UUID.randomUUID().toString();
        String novo = renovado(api, s.refresh());

        for (int i = 0; i < 3; i++) {
            Response r = api.requisicao().header("Cookie", "fintrack_rt=" + s.refresh())
                    .header("X-Correlation-Id", correlacao).post(ROTA);
            ProblemaHttp.exige(r, 401, "token-reused", ROTA);
        }

        Map<String, Object> l = jdbc.queryForMap("select * from audit_log where correlation_id = ?", correlacao);
        assertThat(l.get("action")).isEqualTo("REFRESH_REUSE_DETECTED");
        assertThat(l.get("entity_type")).isEqualTo("user");
        assertThat(l.get("entity_id")).isEqualTo(s.usuario());
        assertThat(l.get("actor_user_id")).isNull();
        assertThat(l.get("ip_hash")).isNotNull();
        assertThat(jdbc.queryForObject("select a::text from audit_log a where correlation_id = ?", String.class,
                correlacao)).doesNotContain(s.refresh()).doesNotContain(novo).doesNotContain(s.email())
                        .doesNotContain(HexFormat.of().formatHex(sha256(s.refresh())));
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ? "
                + "and action = 'REFRESH_REUSE_DETECTED'", Integer.class, s.usuario())).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"test-token-que-nunca-existiu", "x", "%%%", "a.b.c", "\"test-entre-aspas\""})
    void deve_responder_401_sem_efeito_quando_o_cookie_nao_e_um_token_emitido(String valor, ApiClient api)
            throws Exception {
        // prova: cookie malformado é 401, nunca 400 nem 500, e não toca sessão alguma · mata: decodificar sem tratar
        Sessao s = entrar(api);
        String correlacao = UUID.randomUUID().toString();

        Response r = api.requisicao().header("Cookie", "fintrack_rt=" + valor)
                .header("X-Correlation-Id", correlacao).post(ROTA);

        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("Set-Cookie")).isNull();
        nadaConsumido(s.refresh());
        assertThat(jdbc.queryForObject("select count(*) from audit_log where correlation_id = ?", Integer.class,
                correlacao)).isZero();
    }

    @Test
    void deve_responder_401_quando_o_cookie_e_enorme(ApiClient api) {
        // prova: entrada sem teto não vira 500 · mata: gravar ou logar o valor em coluna com limite
        ProblemaHttp.exige(renovar(api, "t".repeat(4000)), 401, "unauthenticated", ROTA);
    }

    @Test
    void deve_responder_401_quando_nao_ha_cookie(ApiClient api) {
        // prova: a rota sem credencial · mata: 400 por cookie obrigatório
        ProblemaHttp.exige(api.requisicao().post(ROTA), 401, "unauthenticated", ROTA);
    }

    @Test
    void deve_responder_401_sem_revogar_quando_o_refresh_venceu(ApiClient api) throws Exception {
        // prova: 14 dias pelo Clock; vencido não é reuso · mata: não conferir a validade; relógio do banco (now())
        Sessao s = entrar(api);
        relogio.avancar(Duration.ofDays(14));

        Response r = renovar(api, s.refresh());

        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("Set-Cookie")).isNull();
        nadaConsumido(s.refresh());
        assertThat(linhas(s.usuario())).isEqualTo(1);
    }

    @Test
    void deve_encerrar_a_familia_30_dias_depois_do_login_quando_ela_e_renovada_sem_parar(ApiClient api)
            throws Exception {
        // prova: D7, renovado a cada rotação e com teto absoluto · mata: só deslizante; teto a partir do último token
        Sessao s = entrar(api);
        Instant fim = instante(linha(s.refresh()).get("created_at")).plus(Duration.ofDays(30));
        relogio.avancar(Duration.ofDays(13));
        String segundo = renovado(api, s.refresh());
        assertThat(instante(linha(segundo).get("expires_at"))).isBefore(fim);
        relogio.avancar(Duration.ofDays(13));

        Response r = renovar(api, segundo);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        String terceiro = refreshDe(r);
        Map<String, Object> l = linha(terceiro);
        assertThat(instante(l.get("expires_at"))).isEqualTo(fim);
        long restante = Duration.between(instante(l.get("created_at")), fim).toSeconds();
        assertThat(restante).isLessThan(Duration.ofDays(5).toSeconds());
        assertThat(r.header("Set-Cookie")).contains("Max-Age=" + restante + ";");
        relogio.avancar(Duration.ofDays(4));
        ProblemaHttp.exige(renovar(api, terceiro), 401, "unauthenticated", ROTA);
    }

    @Test
    void deve_responder_401_sem_marcar_o_uso_quando_o_refresh_foi_revogado_sem_uso(ApiClient api) throws Exception {
        // prova: o que o logout (M-0009) vai gravar já é recusado · mata: ignorar revoked_at
        Sessao s = entrar(api);
        jdbc.update("update refresh_tokens set revoked_at = created_at, revoked_reason = 'LOGOUT' where user_id = ?",
                s.usuario());

        ProblemaHttp.exige(renovar(api, s.refresh()), 401, "unauthenticated", ROTA);

        assertThat(linha(s.refresh()).get("used_at")).isNull();
        assertThat(linha(s.refresh()).get("revoked_reason")).isEqualTo("LOGOUT");
        assertThat(linhas(s.usuario())).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = created_at"})
    void deve_responder_401_sem_consumir_o_token_quando_o_usuario_nao_esta_ativo(String mudanca, ApiClient api)
            throws Exception {
        // prova: P3 · mata: não olhar o usuário; olhar só o status ou só o deleted_at; marcar o uso antes
        Sessao s = entrar(api);
        jdbc.update("update users set " + mudanca + " where id = ?", s.usuario());

        Response r = renovar(api, s.refresh());

        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("Set-Cookie")).isNull();
        nadaConsumido(s.refresh());
        assertThat(linhas(s.usuario())).isEqualTo(1);
    }

    @Test
    void deve_levar_ao_access_novo_os_papeis_do_banco_quando_eles_mudaram(ApiClient api) {
        // prova: o refresh relê o usuário · mata: papéis copiados do login
        Sessao s = entrar(api);
        jdbc.update("update users set roles = array['USER','ADMIN'] where id = ?", s.usuario());

        Response r = renovar(api, s.refresh());

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(ChaveJwtDeTeste.claims(r.jsonPath().getString("accessToken")).get("roles"))
                .isEqualTo(List.of("USER", "ADMIN"));
    }

    @Test
    void deve_manter_os_tokens_fora_do_log_quando_renova_e_quando_ha_reuso(ApiClient api, CapturedOutput saida) {
        // prova: nada de token no log · mata: logar o cookie, o comando, o resultado ou a exceção com o valor
        Sessao s = entrar(api);

        Response r = renovar(api, s.refresh());
        renovar(api, s.refresh());
        renovar(api, refreshDe(r));

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(saida.getAll()).doesNotContain(s.refresh()).doesNotContain(refreshDe(r))
                .doesNotContain(r.jsonPath().getString("accessToken")).doesNotContain(s.email());
    }
}
