package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0010, o bloqueio progressivo de ponta a ponta: aplicação, Postgres e Redis reais, contra o contrato. O limite por IP
 * está alto aqui (ver {@code LimitePorIpE2E}); cada caso usa um e-mail próprio.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class LimiteDeLoginE2E {

    private static final String ROTA = "/api/v1/auth/login";
    private static final String ERRADA = "test-senha-errada-12345";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private static String json(String email, String senha) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", email);
        c.put("password", senha);
        return Cadastros.json(c);
    }

    private static Response entrar(ApiClient api, String email, String senha) {
        return api.requisicao().contentType("application/json").body(json(email, senha)).post(ROTA);
    }

    private static UUID cadastrar(ApiClient api, String email) {
        Response r = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return UUID.fromString(r.jsonPath().getString("id"));
    }

    private static void errarCincoVezes(ApiClient api, String email) {
        for (int i = 1; i <= 5; i++) {
            Response r = entrar(api, email, ERRADA);
            assertThat(r.statusCode()).as("tentativa %d: %s", i, r.asString()).isEqualTo(401);
        }
    }

    private static int retryAfter(Response r) {
        ProblemaHttp.exige(r, 429, "rate-limited", ROTA);
        assertThat(r.header("Set-Cookie")).isNull();
        String valor = r.header("Retry-After");
        assertThat(valor).as("segundos inteiros").matches("[1-9]\\d*");
        return Integer.parseInt(valor);
    }

    private static Map<String, Object> semCorrelacao(Response r) {
        Map<String, Object> m = new HashMap<>(r.jsonPath().getMap("$"));
        assertThat(m.remove("correlationId")).isNotNull();
        return m;
    }

    private int sessoes(UUID usuario) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Integer.class, usuario);
    }

    @Test
    void deve_recusar_com_429_ate_a_senha_certa_quando_o_email_errou_5_vezes(ApiClient api) {
        // prova: o bloqueio protege: durante ele a senha certa não entra, e o usuário não vira LOCKED · mata: conferir a
        // senha antes do bloqueio; sucesso que passa pelo bloqueio; gravar users.status
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);
        errarCincoVezes(api, email);

        Response certa = entrar(api, email, Cadastros.SENHA);

        assertThat(retryAfter(certa)).isBetween(1, 60);
        assertThat(sessoes(id)).isZero();
        assertThat(jdbc.queryForObject("select status from users where id = ?", String.class, id)).isEqualTo("ACTIVE");
    }

    @Test
    void deve_bloquear_igual_o_email_que_nao_existe(ApiClient api) {
        // prova: o 429 não revela se a conta existe · mata: contar só para conta existente; corpo ou espera diferentes
        String existe = Cadastros.emailUnico();
        cadastrar(api, existe);
        String naoExiste = Cadastros.emailUnico();
        errarCincoVezes(api, existe);
        errarCincoVezes(api, naoExiste);

        Response a = entrar(api, existe, ERRADA);
        Response b = entrar(api, naoExiste, ERRADA);

        assertThat(retryAfter(b)).isBetween(retryAfter(a) - 1, retryAfter(a) + 1);
        assertThat(semCorrelacao(b)).isEqualTo(semCorrelacao(a));
        assertThat(b.headers().asList().stream().map(h -> h.getName().toLowerCase(Locale.ROOT)).toList())
                .containsExactlyInAnyOrderElementsOf(
                        a.headers().asList().stream().map(h -> h.getName().toLowerCase(Locale.ROOT)).toList());
    }

    @Test
    void deve_entrar_depois_do_bloqueio_e_recomecar_do_zero(ApiClient api) {
        // prova: o bloqueio vence pelo Clock e o sucesso zera · mata: bloqueio eterno; tempo do Redis no lugar do Clock;
        // sucesso que não zera
        String email = Cadastros.emailUnico();
        cadastrar(api, email);
        errarCincoVezes(api, email);
        relogio.avancar(Duration.ofSeconds(61));

        assertThat(entrar(api, email, Cadastros.SENHA).statusCode()).isEqualTo(200);

        errarCincoVezes(api, email);
        assertThat(retryAfter(entrar(api, email, ERRADA))).isBetween(1, 60);
    }

    @Test
    void deve_dobrar_para_2_minutos_quando_erra_de_novo_depois_do_primeiro_bloqueio(ApiClient api) {
        // prova: a escada chega à resposta HTTP · mata: Retry-After fixo em 60
        String email = Cadastros.emailUnico();
        errarCincoVezes(api, email);
        relogio.avancar(Duration.ofSeconds(61));
        assertThat(entrar(api, email, ERRADA).statusCode()).isEqualTo(401);

        assertThat(retryAfter(entrar(api, email, ERRADA))).isBetween(61, 120);
    }

    @Test
    void deve_bloquear_a_conta_em_qualquer_grafia_que_o_banco_aceita(ApiClient api) {
        // prova: a coluna é citext: a mesma conta por outra grafia não ganha 5 tentativas novas · mata: chave sem
        // normalizar; String.toLowerCase (o İ, que o Postgres leva para i, vira dois caracteres)
        String marca = UUID.randomUUID().toString();
        String email = "test-iris-" + marca + "@exemplo.com";
        cadastrar(api, email);
        String maiusculas = email.toUpperCase(Locale.ROOT);
        String comPonto = "test-İris-" + marca + "@exemplo.com";
        for (String variante : List.of(maiusculas, comPonto)) {
            assertThat(jdbc.queryForObject("select ?::citext = ?::citext", Boolean.class, variante, email))
                    .as("o banco trata %s como a mesma conta", variante).isTrue();
        }
        errarCincoVezes(api, email);

        assertThat(retryAfter(entrar(api, maiusculas, Cadastros.SENHA))).isPositive();
        Response r = ApiClient.semContrato(api.porta()).requisicao().contentType("application/json; charset=UTF-8")
                .body(json(comPonto, Cadastros.SENHA)).post(ROTA);
        ProblemaHttp.exige(r, 429, "rate-limited", ROTA);
    }

    @Test
    void deve_conferir_so_5_senhas_quando_20_tentativas_chegam_juntas(ApiClient api) throws Exception {
        // prova: a rajada não passa do limite (a reserva vem antes do Argon2) · mata: contar só depois do hash
        String email = Cadastros.emailUnico();
        cadastrar(api, email);
        ExecutorService piscina = Executors.newFixedThreadPool(20);
        try {
            List<Future<Integer>> futuras = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futuras.add(piscina.submit(() -> entrar(api, email, ERRADA).statusCode()));
            }
            List<Integer> status = new ArrayList<>();
            for (Future<Integer> f : futuras) {
                status.add(f.get());
            }

            assertThat(status).containsOnly(401, 429);
            assertThat(status.stream().filter(s -> s == 401)).hasSize(5);
        } finally {
            piscina.shutdownNow();
        }
    }

    @Test
    void deve_auditar_o_bloqueio_uma_vez_e_nao_auditar_cada_429(ApiClient api) {
        // prova: a trilha mostra o bloqueio sem poder ser inundada · mata: uma linha por 429; bloqueio sem rastro
        String email = Cadastros.emailUnico();
        String correlacao = UUID.randomUUID().toString();
        for (int i = 0; i < 12; i++) {
            api.requisicao().contentType("application/json").header("X-Correlation-Id", correlacao)
                    .body(json(email, ERRADA)).post(ROTA);
        }

        List<Map<String, Object>> linhas = jdbc.queryForList(
                "select action, actor_user_id, entity_id, ip_hash from audit_log where correlation_id = ?", correlacao);

        assertThat(linhas).extracting(l -> l.get("action")).containsExactlyInAnyOrder("LOGIN_FAILED", "LOGIN_FAILED",
                "LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_FAILED", "LOGIN_BLOCKED");
        assertThat(linhas).allSatisfy(l -> {
            assertThat(l.get("actor_user_id")).isNull();
            assertThat(l.get("entity_id")).isNull();
            assertThat(l.get("ip_hash")).isNotNull();
        });
        assertThat(jdbc.queryForList("select a::text from audit_log a where correlation_id = ?", String.class,
                correlacao)).allSatisfy(l -> assertThat(l).doesNotContain(email));
    }

    @Test
    void deve_manter_o_email_fora_do_log_quando_bloqueia(ApiClient api, CapturedOutput saida) {
        // prova: nada sensível no log · mata: logar a chave em claro ao bloquear
        String email = Cadastros.emailUnico();
        errarCincoVezes(api, email);

        retryAfter(entrar(api, email, ERRADA));

        assertThat(saida.getAll()).doesNotContain(email).doesNotContain(ERRADA);
    }
}
