package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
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
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0008, B9 (ADR-0002 4.3, M4): a corrida do refresh, resolvida no banco. Duas provas deterministas seguram a rotação
 * aberta, antes do commit, por um gatilho de teste que espera um advisory lock que o teste detém; o gatilho vive num banco
 * próprio ({@link BancoProprio}) e não mexe na produção. Uma terceira larga 20 pedidos iguais, 5 vezes.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): o contexto tem banco próprio e não serve a mais ninguém; em cache, o pool dele soma ao
// dos outros e o Postgres singleton recusa conexão («too many clients») às classes seguintes
@DirtiesContext
@Tag("concorrencia")
@Tag("seguranca")
class RefreshConcorrenteIT {

    private static final String ROTA = "/api/v1/auth/refresh";
    private static final int TRAVA_DO_TESTE = 880_008;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(banco);
    }

    private HttpResponse<String> postar(String rota, String corpo, String refresh) throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .POST(corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private String sessao() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(postar(Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null).statusCode()).isEqualTo(201);
        HttpResponse<String> r = postar("/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return refreshDe(r);
    }

    private UUID familiaDe(String refresh) {
        return jdbc().queryForObject("select family_id from refresh_tokens where token_hash = sha256(?)", UUID.class,
                (Object) refresh.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private int contar(String condicao, UUID familia) {
        return jdbc().queryForObject("select count(*) from refresh_tokens where family_id = ? and " + condicao,
                Integer.class, familia);
    }

    private int reusosAuditados(String refresh) {
        return jdbc().queryForObject("select count(*) from audit_log where action = 'REFRESH_REUSE_DETECTED' and "
                + "entity_id = (select user_id from refresh_tokens where token_hash = sha256(?))", Integer.class,
                (Object) refresh.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private int esperandoTrava() {
        return jdbc().queryForObject("select count(*) from pg_stat_activity where datname = current_database() "
                + "and wait_event_type = 'Lock'", Integer.class);
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    /**
     * Manda o primeiro pedido, espera ele parar no gatilho (rotação feita, sem commit), manda o segundo, espera ele parar
     * também no BANCO (ou terminar) e então solta. Devolve as duas respostas, na ordem.
     */
    private List<HttpResponse<String>> sobrepostos(String primeiro, String segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_sucessor() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_sucessor before insert on refresh_tokens for each row "
                    + "when (new.parent_id is not null) execute function test_segura_sucessor()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(() -> postar(ROTA, null, primeiro));
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                assertThat(a.isDone()).as("o primeiro grava o sucessor com parent_id e para no gatilho").isFalse();
                Future<HttpResponse<String>> b = pool.submit(() -> postar(ROTA, null, segundo));
                // uma trava em memória deixaria o segundo parado na JVM: nem no banco, nem terminado
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_sucessor on refresh_tokens");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_dar_um_200_e_um_token_reused_quando_dois_pedidos_usam_o_mesmo_token_ao_mesmo_tempo() throws Exception {
        // prova: nunca dois 200, e o perdedor derruba a família · mata: SELECT e depois UPDATE sem trava nem condição;
        // trava só em memória (synchronized); perdedor que responde unauthenticated
        String token = sessao();

        List<HttpResponse<String>> r = sobrepostos(token, token);

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(401);
        assertThat(r.get(1).body()).contains("urn:fintrack:problem:token-reused");
        UUID familia = familiaDe(token);
        assertThat(contar("parent_id is not null", familia)).isEqualTo(1);
        assertThat(contar("revoked_at is null", familia)).isZero();
        assertThat(reusosAuditados(token)).isEqualTo(1);
    }

    @Test
    void deve_revogar_tambem_o_sucessor_em_voo_quando_o_reuso_de_um_antigo_chega_durante_a_rotacao() throws Exception {
        // prova: a família INTEIRA cai, mesmo o token que ainda não tinha commit · mata: um UPDATE ... WHERE family_id
        // sem serializar a família (a linha nova não está no snapshot dele e sobrevive: o ladrão fica com a sessão)
        String antigo = sessao();
        HttpResponse<String> rotacionado = postar(ROTA, null, antigo);
        assertThat(rotacionado.statusCode()).as(rotacionado.body()).isEqualTo(200);
        String atual = refreshDe(rotacionado);

        List<HttpResponse<String>> r = sobrepostos(atual, antigo);

        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(401);
        assertThat(r.get(1).body()).contains("urn:fintrack:problem:token-reused");
        UUID familia = familiaDe(antigo);
        assertThat(contar("revoked_at is null", familia)).isZero();
        if (r.get(0).statusCode() == 200) {
            assertThat(postar(ROTA, null, refreshDe(r.get(0))).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void deve_dar_exatamente_um_200_quando_20_pedidos_usam_o_mesmo_token() throws Exception {
        // prova: B9, 20 threads x 5 repetições · mata: qualquer janela entre conferir e marcar; 500 por deadlock
        for (int rodada = 1; rodada <= 5; rodada++) {
            String token = sessao();
            ExecutorService pool = Executors.newFixedThreadPool(20);
            CountDownLatch largada = new CountDownLatch(1);
            List<Integer> status = new ArrayList<>();
            List<String> corpos = new ArrayList<>();
            try {
                List<Future<HttpResponse<String>>> futuros = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    futuros.add(pool.submit(() -> {
                        largada.await();
                        return postar(ROTA, null, token);
                    }));
                }
                largada.countDown();
                for (Future<HttpResponse<String>> f : futuros) {
                    HttpResponse<String> r = f.get(120, TimeUnit.SECONDS);
                    status.add(r.statusCode());
                    if (r.statusCode() == 401) {
                        corpos.add(r.body());
                    }
                }
            } finally {
                pool.shutdownNow();
            }

            assertThat(status).as("rodada %d: %s", rodada, status).containsOnly(200, 401);
            assertThat(status.stream().filter(s -> s == 200)).as("rodada %d", rodada).hasSize(1);
            assertThat(corpos).hasSize(19).allSatisfy(c -> assertThat(c).contains("urn:fintrack:problem:token-reused"));
            UUID familia = familiaDe(token);
            assertThat(contar("parent_id is not null", familia)).isEqualTo(1);
            assertThat(contar("revoked_at is null", familia)).isZero();
            assertThat(reusosAuditados(token)).isEqualTo(1);
        }
    }
}
