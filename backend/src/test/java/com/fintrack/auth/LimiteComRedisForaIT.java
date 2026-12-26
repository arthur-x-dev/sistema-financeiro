package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RedisAtrasDoProxy;
import com.fintrack.testsupport.RelogioDeTeste;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0010, Redis fora (ADR-0002 M3 e 4.4): o limite e o bloqueio caem para a memória da instância, contam na métrica e não
 * viram 500 nem espera longa; quando o Redis volta, é ele que vale de novo. Contexto próprio, sobre um Redis atrás de
 * Toxiproxy, que nasce DERRUBADO: a partida também tem de funcionar sem ele.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("resiliencia")
@Tag("seguranca")
class LimiteComRedisForaIT {

    private static final Duration TETO = Duration.ofSeconds(2);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void conexoes(DynamicPropertyRegistry registro) {
        Containers.propriedadesDeConexao().forEach((nome, valor) -> {
            if (!nome.startsWith("spring.data.redis.")) {
                registro.add(nome, () -> valor);
            }
        });
        registro.add("spring.data.redis.host", RedisAtrasDoProxy::host);
        registro.add("spring.data.redis.port", RedisAtrasDoProxy::porta);
        RedisAtrasDoProxy.derrubar();
    }

    @Autowired
    MeterRegistry medidas;

    @Value("${local.server.port}")
    int porta;

    @AfterEach
    void devolver() {
        RedisAtrasDoProxy.devolver();
    }

    private int postar(String caminho, Map<String, Object> corpo) {
        HttpRequest pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho))
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(Cadastros.json(corpo))).build();
        long inicio = System.nanoTime();
        try {
            HttpResponse<String> r = HTTP.send(pedido, HttpResponse.BodyHandlers.ofString());
            assertThat(Duration.ofNanos(System.nanoTime() - inicio)).as("sem espera longa em %s", caminho)
                    .isLessThan(TETO);
            return r.statusCode();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private int entrarErrando(String email) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", email);
        c.put("password", "test-senha-errada-12345");
        return postar("/api/v1/auth/login", c);
    }

    private double quedas() {
        return medidas.get("fintrack.ratelimit.fallback").counter().count();
    }

    private static String email() {
        return "test-" + UUID.randomUUID() + "@exemplo.com";
    }

    /** Primeiro pedido fora da medição de tempo: aquece a aplicação (Argon2, pool), que não é o que se mede. */
    private void aquecer() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", email());
        c.put("password", "test-senha-errada-12345");
        try {
            HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/api/v1/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(Cadastros.json(c))).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void deve_cadastrar_e_bloquear_em_memoria_contando_na_metrica_quando_o_redis_recusa_conexao() {
        // prova: M3: o login continua com limite e o Redis não derruba nada · mata: 500 sem Redis; falhar aberto (sem
        // limite); não contar na métrica
        RedisAtrasDoProxy.derrubar();
        aquecer();
        double antes = quedas();
        String email = email();

        assertThat(postar(Cadastros.ROTA, Cadastros.corpo(email()))).isEqualTo(201);
        for (int i = 1; i <= 5; i++) {
            assertThat(entrarErrando(email)).as("tentativa %d", i).isEqualTo(401);
        }
        assertThat(entrarErrando(email)).isEqualTo(429);

        assertThat(quedas()).isGreaterThan(antes);
    }

    @Test
    void deve_responder_no_tempo_quando_o_redis_aceita_a_conexao_e_nao_responde() {
        // prova: o timeout do Lettuce é curto · mata: o padrão de 60 s; espera somada de vários comandos
        RedisAtrasDoProxy.devolver();
        aquecer();
        RedisAtrasDoProxy.pendurar();
        double antes = quedas();
        String email = email();

        for (int i = 1; i <= 5; i++) {
            assertThat(entrarErrando(email)).as("tentativa %d", i).isEqualTo(401);
        }
        assertThat(entrarErrando(email)).isEqualTo(429);

        assertThat(quedas()).isGreaterThan(antes);
    }

    @Test
    void deve_voltar_a_valer_o_estado_do_redis_quando_ele_volta() {
        // prova: a queda é temporária e o bloqueio do Redis sobrevive a ela; o que se contou em memória não se soma ·
        // mata: ficar em memória para sempre; circuito que nunca fecha
        RedisAtrasDoProxy.devolver();
        aquecer();
        String bloqueado = email();
        Awaits.com(Duration.ofSeconds(60)).until(() -> {
            double antes = quedas();
            entrarErrando(email());
            return quedas() == antes;
        });
        for (int i = 1; i <= 5; i++) {
            assertThat(entrarErrando(bloqueado)).isEqualTo(401);
        }
        assertThat(entrarErrando(bloqueado)).isEqualTo(429);
        long noRedis = RedisAtrasDoProxy.chaves();
        assertThat(noRedis).isPositive();

        RedisAtrasDoProxy.derrubar();
        assertThat(entrarErrando(bloqueado)).as("a memória da instância não conhece o bloqueio do Redis").isEqualTo(401);
        RedisAtrasDoProxy.devolver();

        Awaits.com(Duration.ofSeconds(60)).until(() -> entrarErrando(bloqueado) == 429);
    }

    @Test
    void deve_limitar_o_pedido_de_redefinicao_em_memoria_quando_o_redis_recusa_conexao() {
        // prova: M-0011 com o Redis fora: 3 por e-mail continuam valendo · mata: 500 sem Redis; falhar aberto
        RedisAtrasDoProxy.derrubar();
        aquecer();
        double antes = quedas();
        Map<String, Object> pedido = Map.of("email", email());

        for (int i = 1; i <= 3; i++) {
            assertThat(postar("/api/v1/auth/password/forgot", pedido)).as("pedido %d", i).isEqualTo(202);
        }
        assertThat(postar("/api/v1/auth/password/forgot", pedido)).isEqualTo(429);

        assertThat(quedas()).isGreaterThan(antes);
    }
}
