package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.PostgresAtrasDoProxy;
import com.fintrack.testsupport.RedisAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0009, B10 (ADR-0002 M3 e 4.4): a revogação com o Redis fora, pendurado ou vazio, e com o Postgres fora. Contexto
 * próprio, com os dois atrás de Toxiproxy.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.signup.mode=OPEN", "spring.datasource.hikari.connection-timeout=1000",
            "spring.datasource.hikari.validation-timeout=500"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
@Tag("resiliencia")
@Tag("seguranca")
class RevogacaoComDependenciaForaIT {

    private static final String SAIR = "/api/v1/auth/logout";
    private static final String EU = "/api/v1/users/me";
    private static final Duration TETO = Duration.ofSeconds(5);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void conexoes(DynamicPropertyRegistry registro) {
        Containers.propriedadesDeConexao().forEach((nome, valor) -> {
            if (!nome.startsWith("spring.data.redis.") && !nome.startsWith("spring.datasource.")) {
                registro.add(nome, () -> valor);
            }
        });
        registro.add("spring.data.redis.host", RedisAtrasDoProxy::host);
        registro.add("spring.data.redis.port", RedisAtrasDoProxy::porta);
        registro.add("spring.datasource.url", PostgresAtrasDoProxy::url);
        registro.add("spring.datasource.username", PostgresAtrasDoProxy::usuario);
        registro.add("spring.datasource.password", PostgresAtrasDoProxy::senha);
        RedisAtrasDoProxy.devolver();
        PostgresAtrasDoProxy.devolver();
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HikariDataSource pool;

    /** O caso anterior pode ter derrubado um dos dois: nenhum começa antes de a aplicação voltar a falar com eles. */
    @BeforeEach
    void esperarORedis() {
        bancoDeVolta();
        redisDeVolta();
    }

    @AfterEach
    void devolver() {
        PostgresAtrasDoProxy.devolver();
        RedisAtrasDoProxy.devolver();
    }

    private record Sessao(String access, String refresh) {
    }

    private HttpResponse<String> mandar(String metodo, String rota, String corpo, String access, String refresh) {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .timeout(Duration.ofSeconds(60)).method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        try {
            return HTTP.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Sessao entrar() {
        String email = Cadastros.emailUnico();
        assertThat(mandar("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        HttpResponse<String> r = mandar("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return new Sessao(r.body().split("\"accessToken\":\"")[1].split("\"")[0],
                cookie.substring("fintrack_rt=".length(), cookie.indexOf(';')));
    }

    private int eu(Sessao s) {
        return mandar("GET", EU, null, s.access(), null).statusCode();
    }

    private HttpResponse<String> sair(Sessao s) {
        return mandar("POST", SAIR, null, s.access(), s.refresh());
    }

    /**
     * Religar o proxy não basta: o pool ainda guarda as conexões cortadas, e o Hikari entrega sem conferir a que foi
     * usada há menos de 500 ms, o que fazia o primeiro pedido seguinte levar 500. Descarta todas e espera uma nova
     * atender.
     */
    private void bancoDeVolta() {
        PostgresAtrasDoProxy.devolver();
        pool.getHikariPoolMXBean().softEvictConnections();
        Awaits.com(Duration.ofSeconds(60)).ignoreExceptions()
                .until(() -> jdbc.queryForObject("select 1", Integer.class) == 1);
    }

    private void redisDeVolta() {
        RedisAtrasDoProxy.devolver();
        // o cliente reconecta sozinho; espera até um logout voltar a gravar lá
        Awaits.com(Duration.ofSeconds(60)).until(() -> {
            long antes = RedisAtrasDoProxy.chaves();
            sair(entrar());
            return RedisAtrasDoProxy.chaves() > antes;
        });
    }

    @Test
    void deve_sair_e_continuar_revogado_quando_o_redis_esta_fora_no_logout_e_volta_depois() {
        // prova: 4.4, «token revogado com o Redis fora durante o logout continua revogado depois que ele volta» · mata:
        // 500 ou 503 sem Redis; confiar no «não está» do Redis que voltou sem a chave
        Sessao s = entrar();
        Sessao outra = entrar();
        RedisAtrasDoProxy.derrubar();

        assertThat(sair(s).statusCode()).isEqualTo(204);
        assertThat(eu(s)).as("revogado, com o Redis fora").isEqualTo(401);
        assertThat(eu(outra)).as("token bom, com o Redis fora").isEqualTo(200);

        redisDeVolta();
        assertThat(eu(s)).as("revogado, com o Redis de volta").isEqualTo(401);
    }

    @Test
    void deve_continuar_revogado_quando_o_redis_volta_vazio() {
        // prova: reinício sem persistência não ressuscita token · mata: Redis como única verdade
        Sessao s = entrar();
        assertThat(sair(s).statusCode()).isEqualTo(204);

        RedisAtrasDoProxy.esvaziar();

        assertThat(eu(s)).isEqualTo(401);
    }

    @Test
    void deve_responder_no_tempo_quando_o_redis_aceita_a_conexao_e_nao_responde() {
        // prova: o Redis pendurado custa o timeout curto, não derruba · mata: esperar o padrão do cliente; 503
        Sessao s = entrar();
        assertThat(eu(s)).isEqualTo(200);
        RedisAtrasDoProxy.pendurar();

        long inicio = System.nanoTime();
        assertThat(sair(s).statusCode()).isEqualTo(204);
        assertThat(eu(s)).isEqualTo(401);
        assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isLessThan(TETO);
    }

    @Test
    void deve_recusar_o_revogado_pelo_redis_e_dar_503_ao_token_bom_quando_o_postgres_esta_fora() {
        // prova: a resposta positiva do Redis dispensa o banco; sem o banco não se afirma que o token vale · mata:
        // consultar o Postgres primeiro; aceitar o token sem ler o usuário; 500
        Sessao saiu = entrar();
        Sessao boa = entrar();
        assertThat(sair(saiu).statusCode()).isEqualTo(204);
        PostgresAtrasDoProxy.derrubar();

        assertThat(eu(saiu)).isEqualTo(401);
        HttpResponse<String> r = mandar("GET", EU, null, boa.access(), null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(503);
        assertThat(r.body()).contains("urn:fintrack:problem:provider-unavailable");
    }

    @Test
    void deve_responder_503_sem_dizer_que_saiu_e_deixar_repetir_quando_os_dois_estao_fora() {
        // prova: M3, «com os dois fora, 503»; nada pela metade, o cookie fica · mata: 204 sem gravação durável; 500;
        // Set-Cookie no 503; revogação só no Redis que se perde
        Sessao s = entrar();
        RedisAtrasDoProxy.derrubar();
        PostgresAtrasDoProxy.derrubar();

        HttpResponse<String> saida = sair(s);
        assertThat(saida.statusCode()).as(saida.body()).isEqualTo(503);
        assertThat(saida.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(saida.body()).contains("urn:fintrack:problem:provider-unavailable").doesNotContain("jdbc");
        assertThat(eu(s)).isEqualTo(503);

        devolver();
        bancoDeVolta();
        Awaits.com(Duration.ofSeconds(60)).until(() -> eu(s) == 200);
        assertThat(sair(s).statusCode()).isEqualTo(204);
        assertThat(eu(s)).isEqualTo(401);
        assertThat(jdbc.queryForObject("select count(*) from revoked_access_tokens where jti = ?::uuid",
                Integer.class, ChaveJwtDeTeste.claims(s.access()).get("jti"))).isEqualTo(1);
    }
}
