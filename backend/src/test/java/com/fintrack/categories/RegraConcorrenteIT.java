package com.fintrack.categories;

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
 * M-0051, B9: as corridas das regras, com a ordem forçada por um gatilho de teste que segura o primeiro pedido antes do
 * commit (o arranjo do {@code CategoriaConcorrenteIT}).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class RegraConcorrenteIT {

    private static final String ROTA = "/api/v1/category-rules";
    private static final String CATEGORIAS = "/api/v1/categories";
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";
    private static final int TRAVA_DO_TESTE = 880_051;

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private HttpResponse<String> pedir(String metodo, String rota, String corpo, String access, String etag)
            throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .method(metodo, HttpRequest.BodyPublishers.ofString(corpo))
                .header("Content-Type", "application/json");
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        if (etag != null) {
            pedido.header("If-Match", etag);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String entrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
    }

    private static String corpo(String padrao, String categoria) {
        return Cadastros.json(Map.of("matchField", "DESCRIPTION", "matchType", "CONTAINS", "pattern", padrao,
                "categoryId", categoria));
    }

    private String nova(String access, String rota, String corpo) throws Exception {
        HttpResponse<String> r = pedir("POST", rota, corpo, access, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
    }

    private String categoria(String access) throws Exception {
        return nova(access, CATEGORIAS,
                Cadastros.json(Map.of("name", "test-" + UUID.randomUUID(), "kind", "EXPENSE")));
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return new JdbcTemplate(banco).queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    private static <T> List<T> juntos(int quantos, java.util.concurrent.Callable<T> pedido) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(quantos);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<T>> futuros = new ArrayList<>();
            for (int i = 0; i < quantos; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return pedido.call();
                }));
            }
            largada.countDown();
            List<T> respostas = new ArrayList<>();
            for (Future<T> f : futuros) {
                respostas.add(f.get(60, TimeUnit.SECONDS));
            }
            return respostas;
        } finally {
            pool.shutdownNow();
        }
    }

    /** O primeiro pedido para no gatilho, antes do commit; o segundo chega enquanto isso. */
    private List<HttpResponse<String>> emFila(String quando, String tabela, java.util.concurrent.Callable<HttpResponse<String>> primeiro,
            java.util.concurrent.Callable<HttpResponse<String>> segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_regra() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_regra " + quando + " on " + tabela + " for each row "
                    + "execute function test_segura_regra()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(primeiro);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<HttpResponse<String>> b = pool.submit(segundo);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura_regra on " + tabela);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Só as da categoria do caso: o banco é o mesmo para a classe toda. */
    private int regrasVivas(String categoria) {
        return new JdbcTemplate(banco).queryForObject("select count(*) from category_rules "
                + "where deleted_at is null and category_id = ?::uuid", Integer.class, categoria);
    }

    @Test
    void deve_gravar_uma_so_quando_vinte_pedidos_criam_a_mesma_regra() throws Exception {
        // prova: quem garante é o índice, e a corrida é 409 · mata: só «existe?» antes do insert; violação do índice
        // virando 500. A categoria é do sistema: a trava dela é compartilhada e não enfileira os pedidos
        String access = entrar();
        String padrao = "test-" + UUID.randomUUID();

        List<HttpResponse<String>> respostas = juntos(20,
                () -> pedir("POST", ROTA, corpo(padrao, MERCADO), access, null));

        assertThat(respostas).extracting(HttpResponse::statusCode).containsOnly(201, 409)
                .filteredOn(s -> s == 201).hasSize(1);
        assertThat(new JdbcTemplate(banco).queryForObject("select count(*) from category_rules where pattern = ?",
                Integer.class, padrao)).isEqualTo(1);
    }

    @Test
    void deve_recusar_a_regra_quando_a_categoria_esta_sendo_excluida() throws Exception {
        // prova: a criação trava a categoria e a relê · mata: conferir com select sem trava (a FK não barra a exclusão
        // lógica) e gravar regra viva de categoria excluída
        String access = entrar();
        String categoria = categoria(access);

        List<HttpResponse<String>> r = emFila("before update", "categories",
                () -> pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null),
                () -> pedir("POST", ROTA, corpo("test-regra-tardia", categoria), access, null));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains("\"categoryId\"");
        assertThat(regrasVivas(categoria)).isZero();
    }

    @Test
    void deve_levar_a_regra_que_estava_nascendo_quando_a_categoria_e_excluida() throws Exception {
        // prova: a exclusão espera a criação e leva a regra dela · mata: apagar as regras antes de travar a categoria
        String access = entrar();
        String categoria = categoria(access);

        List<HttpResponse<String>> r = emFila("after insert", "category_rules",
                () -> pedir("POST", ROTA, corpo("test-regra-a-tempo", categoria), access, null),
                () -> pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(201, 204);
        assertThat(regrasVivas(categoria)).isZero();
    }

    @Test
    void deve_recusar_a_troca_para_a_categoria_que_esta_sendo_excluida() throws Exception {
        // prova: o PATCH trava a categoria nova, como o POST · mata: trava só na criação
        String access = entrar();
        String categoria = categoria(access);
        String regra = nova(access, ROTA, corpo("test-regra-que-muda", MERCADO));

        List<HttpResponse<String>> r = emFila("before update", "categories",
                () -> pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null),
                () -> pedir("PATCH", ROTA + "/" + regra, "{\"categoryId\":\"" + categoria + "\"}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(204, 400);
        assertThat(regrasVivas(categoria)).isZero();
    }

    @Test
    void deve_gravar_uma_so_quando_duas_edicoes_chegam_com_a_mesma_etag() throws Exception {
        // prova: lock otimista · mata: comparar a versão em Java e gravar sem «where version = ?»
        String access = entrar();
        String regra = nova(access, ROTA, corpo("test-duas-edicoes", MERCADO));

        List<HttpResponse<String>> r = emFila("before update", "category_rules",
                () -> pedir("PATCH", ROTA + "/" + regra, "{\"priority\":1}", access, "\"0\""),
                () -> pedir("PATCH", ROTA + "/" + regra, "{\"priority\":2}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).containsExactly(200, 409);
        assertThat(new JdbcTemplate(banco).queryForMap("select priority, version from category_rules where id = ?::uuid",
                regra)).containsEntry("priority", 1).containsEntry("version", 1L);
    }

    @Test
    void deve_auditar_uma_exclusao_so_quando_duas_chegam_juntas() throws Exception {
        // prova: a segunda não grava nem registra · mata: update sem «deleted_at is null»; zero linhas virando 204
        String access = entrar();
        String regra = nova(access, ROTA, corpo("test-duas-exclusoes", MERCADO));

        List<HttpResponse<String>> r = emFila("before update", "category_rules",
                () -> pedir("DELETE", ROTA + "/" + regra, "", access, null),
                () -> pedir("DELETE", ROTA + "/" + regra, "", access, null));

        assertThat(r).extracting(HttpResponse::statusCode).containsExactly(204, 404);
        assertThat(new JdbcTemplate(banco).queryForObject("select count(*) from audit_log "
                + "where action = 'CATEGORY_RULE_DELETED' and entity_id = ?::uuid", Integer.class, regra))
                .isEqualTo(1);
    }

    @Test
    void deve_recusar_a_edicao_da_regra_que_a_exclusao_da_categoria_esta_levando() throws Exception {
        // prova: sem trocar de categoria, a versão velha não grava na regra que saiu · mata: update sem versão e sem
        // «deleted_at is null»; 200 para regra excluída
        String access = entrar();
        String categoria = categoria(access);
        String regra = nova(access, ROTA, corpo("test-regra-levada", categoria));

        List<HttpResponse<String>> r = emFila("before update", "category_rules",
                () -> pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null),
                () -> pedir("PATCH", ROTA + "/" + regra, "{\"priority\":1}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(204, 409);
        assertThat(regrasVivas(categoria)).isZero();
    }

    @Test
    void deve_manter_a_categoria_quando_a_exclusao_das_regras_falha() throws Exception {
        // prova: a mesma transação · mata: regras apagadas depois do commit ou em outra transação
        String access = entrar();
        String categoria = categoria(access);
        nova(access, ROTA, corpo("test-regra-que-nao-sai", categoria));
        try (Connection c = banco.getConnection()) {
            sql(c, "create or replace function test_falha_regra() returns trigger language plpgsql as "
                    + "$f$ begin raise exception 'test-falha'; end $f$");
            sql(c, "create or replace trigger test_falha_regra before update on category_rules for each row "
                    + "execute function test_falha_regra()");
            try {
                assertThat(pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null).statusCode())
                        .isEqualTo(500);
            } finally {
                sql(c, "drop trigger test_falha_regra on category_rules");
            }
        }

        assertThat(new JdbcTemplate(banco).queryForObject("select deleted_at is null from categories "
                + "where id = ?::uuid", Boolean.class, categoria)).isTrue();
        assertThat(regrasVivas(categoria)).isEqualTo(1);
    }
}
