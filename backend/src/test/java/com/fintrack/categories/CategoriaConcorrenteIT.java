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
 * M-0048, B9: as corridas das categorias. Nas duas do pai com a filha, um gatilho de teste segura o primeiro pedido antes
 * do commit (o arranjo do {@code PerfilConcorrenteIT}).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class CategoriaConcorrenteIT {

    private static final String ROTA = "/api/v1/categories";
    private static final int TRAVA_DO_TESTE = 880_048;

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

    private static String corpo(String nome, String pai) {
        return pai == null ? Cadastros.json(Map.of("name", nome, "kind", "EXPENSE"))
                : Cadastros.json(Map.of("name", nome, "kind", "EXPENSE", "parentId", pai));
    }

    private String nova(String access, String nome) throws Exception {
        HttpResponse<String> r = pedir("POST", ROTA, corpo(nome, null), access, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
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
    private List<HttpResponse<String>> emFila(String quando, java.util.concurrent.Callable<HttpResponse<String>> primeiro,
            java.util.concurrent.Callable<HttpResponse<String>> segundo) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura_categoria() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura_categoria " + quando + " on categories for each row "
                    + "execute function test_segura_categoria()");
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
                sql(trava, "drop trigger test_segura_categoria on categories");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Só as do pai do caso: o banco é da classe inteira. */
    private int filhasVivasDePaiExcluido(String pai) {
        return new JdbcTemplate(banco).queryForObject("select count(*) from categories f join categories p "
                + "on p.id = f.parent_id where f.deleted_at is null and p.deleted_at is not null and p.id = ?::uuid",
                Integer.class, pai);
    }

    @Test
    void deve_gravar_uma_so_quando_vinte_pedidos_criam_o_mesmo_nome() throws Exception {
        // prova: quem garante é o índice, e a corrida é 409 · mata: só «existe?» antes do insert; violação do índice
        // virando 500
        String access = entrar();
        String nome = "test-" + UUID.randomUUID();

        List<HttpResponse<String>> respostas = juntos(20, () -> pedir("POST", ROTA, corpo(nome, null), access, null));

        assertThat(respostas).extracting(HttpResponse::statusCode).containsOnly(201, 409)
                .filteredOn(s -> s == 201).hasSize(1);
        assertThat(new JdbcTemplate(banco).queryForObject("select count(*) from categories where name = ?",
                Integer.class, nome)).isEqualTo(1);
    }

    @Test
    void deve_recusar_a_filha_quando_o_pai_esta_sendo_excluido() throws Exception {
        // prova: a criação espera a exclusão do pai e o relê · mata: conferir o pai com select sem trava (a FK não
        // barra a exclusão lógica) e criar filha de pai excluído
        String access = entrar();
        String pai = nova(access, "test-pai-excluido");

        List<HttpResponse<String>> r = emFila("before update",
                () -> pedir("DELETE", ROTA + "/" + pai, "", access, null),
                () -> pedir("POST", ROTA, corpo("test-filha-tardia", pai), access, null));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains("\"parentId\"");
        assertThat(filhasVivasDePaiExcluido(pai)).isZero();
    }

    @Test
    void deve_recusar_a_exclusao_do_pai_quando_a_filha_esta_nascendo() throws Exception {
        // prova: a exclusão trava o pai ANTES de procurar filhas · mata: um só update «where not exists (filha)», que
        // não vê a filha ainda sem commit
        String access = entrar();
        String pai = nova(access, "test-pai-mantido");

        List<HttpResponse<String>> r = emFila("after insert",
                () -> pedir("POST", ROTA, corpo("test-filha-a-tempo", pai), access, null),
                () -> pedir("DELETE", ROTA + "/" + pai, "", access, null));

        assertThat(r).extracting(HttpResponse::statusCode).as(r.get(1).body()).containsExactly(201, 409);
        assertThat(filhasVivasDePaiExcluido(pai)).isZero();
    }

    @Test
    void deve_gravar_uma_so_quando_duas_edicoes_chegam_com_a_mesma_etag() throws Exception {
        // prova: lock otimista · mata: comparar a versão em Java e gravar sem «where version = ?»
        String access = entrar();
        String id = nova(access, "test-duas-edicoes");

        List<HttpResponse<String>> r = emFila("before update",
                () -> pedir("PATCH", ROTA + "/" + id, "{\"name\":\"test-primeira\"}", access, "\"0\""),
                () -> pedir("PATCH", ROTA + "/" + id, "{\"name\":\"test-segunda\"}", access, "\"0\""));

        assertThat(r).extracting(HttpResponse::statusCode).containsExactly(200, 409);
        assertThat(new JdbcTemplate(banco).queryForMap("select name, version from categories where id = ?::uuid", id))
                .containsEntry("name", "test-primeira").containsEntry("version", 1L);
    }
}
