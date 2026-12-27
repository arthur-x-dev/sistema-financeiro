package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0009, o fluxo E2E 1 (cadastro → login → refresh → logout) e o «access token após logout» da lista 4.2: aplicação,
 * Postgres e Redis reais e o contrato {@code docs/artifacts/api.yml}.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class LogoutE2E {

    private static final String ROTA = "/api/v1/auth/logout";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String EU = "/api/v1/users/me";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    StringRedisTemplate redis;

    private record Sessao(UUID usuario, String email, String access, String refresh) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        return login(api, UUID.fromString(c.jsonPath().getString("id")), email);
    }

    private static Sessao login(ApiClient api, UUID usuario, String email) {
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Sessao(usuario, email, r.jsonPath().getString("accessToken"), refreshDe(r));
    }

    private static String refreshDe(Response r) {
        String cookie = r.header("Set-Cookie");
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private static Response sair(ApiClient api, String access, String refresh) {
        var pedido = api.requisicao().header("Authorization", "Bearer " + access);
        if (refresh != null) {
            pedido = pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        return pedido.post(ROTA);
    }

    private static Response eu(ApiClient api, String access) {
        return ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + access).get(EU);
    }

    private static Response renovar(ApiClient api, String refresh) {
        return api.requisicao().header("Cookie", "fintrack_rt=" + refresh).post(REFRESH);
    }

    private static String claim(String access, String nome) {
        return String.valueOf(ChaveJwtDeTeste.claims(access).get(nome));
    }

    private int revogados(String access) {
        return jdbc.queryForObject("select count(*) from revoked_access_tokens where jti = ?::uuid", Integer.class,
                claim(access, "jti"));
    }

    private int vivas(UUID usuario) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, usuario);
    }

    private int saidasAuditadas(UUID usuario) {
        return jdbc.queryForObject("select count(*) from audit_log where action = 'LOGOUT' and entity_id = ?",
                Integer.class, usuario);
    }

    private static byte[] sha256(String texto) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void deve_cadastrar_entrar_renovar_e_sair_e_o_access_token_deixa_de_valer(ApiClient api, CapturedOutput log)
            throws Exception {
        // prova: E2E 1 e «access token após logout» (4.2) · mata: revogar só o refresh; gravar só no Redis ou só no
        // Postgres; expires_at que não é o do token; motivo errado; token em claro em algum lugar
        Sessao s = entrar(api);
        Response renovado = renovar(api, s.refresh());
        assertThat(renovado.statusCode()).as(renovado.asString()).isEqualTo(200);
        String access = renovado.jsonPath().getString("accessToken");
        String refresh = refreshDe(renovado);
        assertThat(eu(api, access).statusCode()).isEqualTo(200);

        Response r = sair(api, access, refresh);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.header("Set-Cookie")).startsWith("fintrack_rt=;").contains("Max-Age=0", "Path=/api/v1/auth");
        Response depois = eu(api, access);
        ProblemaHttp.exige(depois, 401, "unauthenticated", EU);
        assertThat(depois.header("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
        ProblemaHttp.exige(renovar(api, refresh), 401, "unauthenticated", REFRESH);
        assertThat(vivas(s.usuario())).isZero();
        assertThat(jdbc.queryForObject("select revoked_reason from refresh_tokens where token_hash = ?", String.class,
                (Object) sha256(refresh))).isEqualTo("LOGOUT");
        Timestamp expira = jdbc.queryForObject("select expires_at from revoked_access_tokens where jti = ?::uuid",
                Timestamp.class, claim(access, "jti"));
        assertThat(expira.toInstant()).isEqualTo(Instant.ofEpochSecond(Long.parseLong(claim(access, "exp"))));
        String chave = "fintrack:revogado:" + claim(access, "jti");
        assertThat(redis.getExpire(chave, TimeUnit.MILLISECONDS)).isBetween(890_000L, 900_000L);
        assertThat(redis.opsForValue().get(chave)).isEqualTo("1");

        Map<String, Object> linha = jdbc.queryForMap(
                "select * from audit_log where action = 'LOGOUT' and entity_id = ?", s.usuario());
        assertThat(linha.get("actor_user_id")).isEqualTo(s.usuario());
        assertThat(linha.get("entity_type")).isEqualTo("user");
        assertThat(linha.get("ip_hash")).isNotNull();
        assertThat(String.valueOf(linha.get("details"))).doesNotContain(claim(access, "jti"));
        assertThat(log.getAll()).doesNotContain(access).doesNotContain(refresh).doesNotContain(s.email());
    }

    @Test
    void deve_dar_401_na_repeticao_sem_duplicar_nada_quando_o_logout_volta_com_o_mesmo_token(ApiClient api) {
        // prova: repetir não revoga de novo nem audita de novo · mata: rota sem autenticação; insert sem conflito
        Sessao s = entrar(api);
        assertThat(sair(api, s.access(), s.refresh()).statusCode()).isEqualTo(204);

        Response repetido = sair(api, s.access(), s.refresh());

        ProblemaHttp.exige(repetido, 401, "unauthenticated", ROTA);
        assertThat(revogados(s.access())).isEqualTo(1);
        assertThat(saidasAuditadas(s.usuario())).isEqualTo(1);
    }

    @Test
    void deve_encerrar_so_a_sessao_do_cookie_quando_a_pessoa_tem_outra(ApiClient api) {
        // prova: sair neste aparelho não sai nos outros · mata: encerrarSessoes (todas as famílias do usuário)
        Sessao aqui = entrar(api);
        Sessao ali = login(api, aqui.usuario(), aqui.email());

        assertThat(sair(api, aqui.access(), aqui.refresh()).statusCode()).isEqualTo(204);

        assertThat(eu(api, ali.access()).statusCode()).isEqualTo(200);
        assertThat(renovar(api, ali.refresh()).statusCode()).isEqualTo(200);
    }

    @Test
    void deve_nao_tocar_na_sessao_alheia_quando_o_cookie_e_de_outro_usuario(ApiClient api) {
        // prova: ADR-0001 §4 · mata: encerrar a família do cookie sem comparar o dono; 403 ou 404 que revela o dono
        Sessao ana = entrar(api);
        Sessao bia = entrar(api);

        Response r = sair(api, ana.access(), bia.refresh());

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
        assertThat(r.header("Set-Cookie")).contains("Max-Age=0");
        assertThat(renovar(api, bia.refresh()).statusCode()).isEqualTo(200);
        assertThat(eu(api, bia.access()).statusCode()).isEqualTo(200);
        assertThat(eu(api, ana.access()).statusCode()).isEqualTo(401);
        assertThat(saidasAuditadas(bia.usuario())).isZero();
    }

    @Test
    void deve_derrubar_o_sucessor_quando_o_cookie_apresentado_ja_foi_trocado(ApiClient api) {
        // prova: um cookie atrasado (outra aba renovou) ainda encerra a sessão · mata: exigir token não usado
        Sessao s = entrar(api);
        Response renovado = renovar(api, s.refresh());
        String sucessor = refreshDe(renovado);

        assertThat(sair(api, renovado.jsonPath().getString("accessToken"), s.refresh()).statusCode()).isEqualTo(204);

        assertThat(vivas(s.usuario())).isZero();
        ProblemaHttp.exige(renovar(api, sucessor), 401, "unauthenticated", REFRESH);
    }

    @Test
    void deve_sair_depois_de_renovar_quando_a_pessoa_volta_horas_depois(ApiClient api) {
        // prova: com o access vencido o caminho é renovar e sair; o 401 não apaga o cookie · mata: aceitar token
        // vencido; 401 que apaga o cookie e deixa a família viva sem como encerrar
        Sessao s = entrar(api);
        relogio.avancar(Duration.ofHours(2));

        Response vencido = sair(api, s.access(), s.refresh());

        ProblemaHttp.exige(vencido, 401, "unauthenticated", ROTA);
        assertThat(vencido.header("Set-Cookie")).isNull();
        assertThat(vivas(s.usuario())).isEqualTo(1);
        Response renovado = renovar(api, s.refresh());
        assertThat(renovado.statusCode()).as(renovado.asString()).isEqualTo(200);
        assertThat(sair(api, renovado.jsonPath().getString("accessToken"), refreshDe(renovado)).statusCode())
                .isEqualTo(204);
        assertThat(vivas(s.usuario())).isZero();
    }

    @Test
    void deve_dar_ao_redis_so_o_tempo_que_resta_quando_o_token_ja_esta_no_fim(ApiClient api) {
        // prova: o TTL é exp - agora, pelo Clock · mata: TTL fixo de 15 min; TTL pelo relógio do sistema
        Sessao s = entrar(api);
        relogio.avancar(Duration.ofMinutes(10));

        assertThat(sair(api, s.access(), s.refresh()).statusCode()).isEqualTo(204);

        assertThat(redis.getExpire("fintrack:revogado:" + claim(s.access(), "jti"), TimeUnit.MILLISECONDS))
                .isBetween(290_000L, 300_000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fintrack_rt=", "fintrack_rt", "fintrack_rt=\"", "fintrack_rt=a b;;;=",
        "fintrack_rt=%00%ff", "fintrack_rt=../../x", "fintrack_rt=aaaa; fintrack_rt=bbbb",
        "fintrack_rt='; drop table users; --", "=;=;="})
    void deve_responder_204_e_nunca_500_quando_o_cookie_e_hostil(String cookie, ApiClient api) throws Exception {
        // prova: lixo no cabeçalho não derruba a saída nem toca no que não é dele · mata: NullPointer, decodificação
        // ou SQL concatenado
        Sessao s = entrar(api);
        HttpResponse<String> r = cru(api, s.access(), cookie);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
        assertThat(revogados(s.access())).isEqualTo(1);
        assertThat(vivas(s.usuario())).isEqualTo(1);
    }

    @Test
    void deve_responder_204_quando_o_cookie_tem_quatro_mil_caracteres(ApiClient api) throws Exception {
        // prova: valor grande é só mais um que não se conhece · mata: coluna de texto ou limite que estoura em 500
        Sessao s = entrar(api);

        assertThat(cru(api, s.access(), "fintrack_rt=" + "a".repeat(4000)).statusCode()).isEqualTo(204);
    }

    private static HttpResponse<String> cru(ApiClient api, String access, String cookie) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + api.porta() + ROTA))
                        .header("Authorization", "Bearer " + access).header("Cookie", cookie)
                        .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void deve_gravar_uma_vez_e_auditar_uma_vez_quando_dez_logouts_chegam_juntos(ApiClient api) throws Exception {
        // prova: dois cliques ou duas abas não dão 500 nem linha dupla · mata: insert sem on conflict (chave repetida
        // vira 500); auditar por pedido
        Sessao s = entrar(api);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch largada = new CountDownLatch(1);
        List<Integer> status = new ArrayList<>();
        try {
            List<Future<Integer>> futuros = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return cru(api, s.access(), "fintrack_rt=" + s.refresh()).statusCode();
                }));
            }
            largada.countDown();
            for (Future<Integer> f : futuros) {
                status.add(f.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(status).contains(204).isSubsetOf(204, 401);
        assertThat(revogados(s.access())).isEqualTo(1);
        assertThat(saidasAuditadas(s.usuario())).isEqualTo(1);
        assertThat(vivas(s.usuario())).isZero();
    }
}
