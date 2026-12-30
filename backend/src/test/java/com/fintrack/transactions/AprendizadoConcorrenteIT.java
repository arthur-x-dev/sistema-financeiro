package com.fintrack.transactions;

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
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * M-0052, B9: as corridas da categorização e do aprendizado. A ordem de trava é uma só: categoria, transação, regra (e a
 * da M-0049, categoria, transação, contas). As ordens são forçadas por trava no banco; os casos de 20 threads × 5 vêm
 * depois, como rede.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
class AprendizadoConcorrenteIT {

    private static final int TRAVA_DO_TESTE = 880_052;
    private static final int THREADS = 20;
    private static final String TRANSACOES = "/api/v1/transactions";
    private static final String CATEGORIAS = "/api/v1/categories";
    private static final String REGRAS = "/api/v1/category-rules";
    /** A do sistema. */
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private interface Pedido {
        HttpResponse<String> enviar() throws Exception;
    }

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

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return new JdbcTemplate(banco).queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    private String entrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null)
                .body().split("\"accessToken\":\"")[1].split("\"")[0];
    }

    private static String idDe(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return r.body().split("\"id\":\"")[1].split("\"")[0];
    }

    /** Conta em reais com abertura de 100,00. */
    private String conta(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/accounts", "{\"type\":\"CHECKING\",\"name\":\"Teste\","
                + "\"openingBalance\":{\"amount\":\"100.00\",\"currency\":\"BRL\"}}", access, null));
    }

    private String categoria(String access) throws Exception {
        return idDe(pedir("POST", "/api/v1/categories",
                "{\"name\":\"Teste " + UUID.randomUUID() + "\",\"kind\":\"EXPENSE\"}", access, null));
    }

    private static String corpo(String conta, String estabelecimento) {
        return "{\"accountId\":\"" + conta + "\",\"amount\":{\"amount\":\"1.00\",\"currency\":\"BRL\"},"
                + "\"direction\":\"DEBIT\",\"bookedAt\":\"2026-01-10T12:00:00Z\",\"description\":\"Teste\","
                + "\"merchantName\":\"" + estabelecimento + "\"}";
    }

    private Pedido lancar(String access, String conta, String estabelecimento) {
        return () -> pedir("POST", TRANSACOES, corpo(conta, estabelecimento), access, null);
    }

    private String transacao(String access, String conta, String estabelecimento) throws Exception {
        return idDe(lancar(access, conta, estabelecimento).enviar());
    }

    private Pedido corrigir(String access, String id, String categoria) {
        return () -> pedir("PUT", TRANSACOES + "/" + id + "/category", "{\"categoryId\":\"" + categoria + "\"}",
                access, "\"0\"");
    }

    private Pedido excluirCategoria(String access, String categoria) {
        return () -> pedir("DELETE", CATEGORIAS + "/" + categoria, "", access, null);
    }

    private String regra(String access, String padrao, String categoria, int prioridade) throws Exception {
        return idDe(pedir("POST", REGRAS, "{\"matchField\":\"MERCHANT\",\"matchType\":\"EQUALS\",\"pattern\":\""
                + padrao + "\",\"categoryId\":\"" + categoria + "\",\"priority\":" + prioridade + "}", access,
                null));
    }

    private static String estabelecimento() {
        return "teste " + UUID.randomUUID();
    }

    /** As categorias das regras vivas daquele texto: o banco é o mesmo para a classe toda. */
    private List<String> regrasVivas(String padrao) {
        return new JdbcTemplate(banco).queryForList("select category_id::text from category_rules "
                + "where pattern = ? and deleted_at is null", String.class, padrao);
    }

    private String categoriaDe(String transacao) {
        return new JdbcTemplate(banco).queryForObject("select category_id::text from transactions where id = ?::uuid",
                String.class, transacao);
    }

    private String regraDe(String padrao) {
        return new JdbcTemplate(banco).queryForObject("select id::text from category_rules "
                + "where pattern = ? and deleted_at is null", String.class, padrao);
    }

    /**
     * Segura o primeiro pedido no gatilho, com as travas que ele já tem, deixa o segundo chegar a uma trava e solta os
     * dois.
     */
    private List<HttpResponse<String>> emFila(String quando, String tabela, Pedido primeiro, Pedido segundo)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura " + quando + " on " + tabela + " for each row "
                    + "execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(primeiro::enviar);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                Future<HttpResponse<String>> b = pool.submit(segundo::enviar);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura on " + tabela);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Trava de fora a linha {@code presa}, manda o pedido e, com ele esperando nela, exige que a linha {@code livre}
     * ainda não esteja travada. É a prova da ordem, sem deadlock e sem sorte.
     */
    private HttpResponse<String> exigirOrdem(String tabelaPresa, String presa, String tabelaLivre, String livre,
            Pedido pedido) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection fora = banco.getConnection(); Connection sonda = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from " + tabelaPresa + " where id = '" + presa + "' for no key update");
            Future<HttpResponse<String>> resposta;
            try {
                resposta = pool.submit(pedido::enviar);
                Awaits.PADRAO.until(() -> resposta.isDone() || esperandoTrava() >= 1);
                assertThat(resposta.isDone()).as("o pedido esperou a trava de %s", tabelaPresa).isFalse();
                // «no key update» não conflita com a trava que a chave estrangeira põe
                sql(sonda, "select 1 from " + tabelaLivre + " where id = '" + livre + "' for no key update nowait");
            } finally {
                fora.rollback();
            }
            return resposta.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Todos largam juntos. */
    private List<HttpResponse<String>> juntos(List<Pedido> pedidos) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<HttpResponse<String>>> futuros = pedidos.stream().map(p -> pool.submit(() -> {
                largada.await();
                return p.enviar();
            })).toList();
            largada.countDown();
            List<HttpResponse<String>> respostas = new ArrayList<>();
            for (Future<HttpResponse<String>> f : futuros) {
                respostas.add(f.get(60, TimeUnit.SECONDS));
            }
            return respostas;
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Integer> status(List<HttpResponse<String>> respostas) {
        return respostas.stream().map(HttpResponse::statusCode).toList();
    }

    // ---- duas correções --------------------------------------------------------------------------------------------

    @Test
    void deve_deixar_uma_regra_quando_duas_correcoes_do_mesmo_estabelecimento_se_cruzam() throws Exception {
        // prova: o «Testes» da fase · mata: conferir se existe e depois inserir (409 ou 500 na segunda); «do nothing»
        // (a segunda não troca); duas regras
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String a = categoria(access);
        String b = categoria(access);
        String primeira = transacao(access, conta, loja);
        String segunda = transacao(access, conta, loja);

        List<HttpResponse<String>> r = emFila("after insert", "category_rules", corrigir(access, primeira, a),
                corrigir(access, segunda, b));

        assertThat(status(r)).as(r.get(1).body()).containsExactly(200, 200);
        assertThat(regrasVivas(loja)).containsExactly(b);
    }

    @Test
    void deve_ensinar_so_a_categoria_que_venceu_quando_duas_correcoes_tem_a_mesma_etag() throws Exception {
        // prova: um 200 e um 409, e a regra da que venceu · mata: ensinar fora da transação de banco ou antes de a
        // versão ser conferida na escrita
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String a = categoria(access);
        String b = categoria(access);
        String id = transacao(access, conta, loja);

        List<HttpResponse<String>> r = emFila("before update", "transactions", corrigir(access, id, a),
                corrigir(access, id, b));

        assertThat(status(r)).containsExactly(200, 409);
        assertThat(regrasVivas(loja)).containsExactly(a);
        assertThat(categoriaDe(id)).isEqualTo(a);
    }

    @Test
    void deve_desfazer_a_correcao_quando_a_regra_nao_pode_ser_gravada() throws Exception {
        // prova: categoria e regra na mesma transação de banco · mata: regra gravada depois do commit; falha engolida
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String id = transacao(access, conta, loja);
        try (Connection c = banco.getConnection()) {
            sql(c, "create or replace function test_falha_aprendizado() returns trigger language plpgsql as "
                    + "$f$ begin raise exception 'test-falha'; end $f$");
            sql(c, "create or replace trigger test_falha_aprendizado before insert on category_rules for each row "
                    + "execute function test_falha_aprendizado()");
            try {
                assertThat(corrigir(access, id, MERCADO).enviar().statusCode()).isEqualTo(500);
            } finally {
                sql(c, "drop trigger test_falha_aprendizado on category_rules");
            }
        }

        assertThat(categoriaDe(id)).isNull();
    }

    // ---- a ordem de trava ------------------------------------------------------------------------------------------

    @Test
    void deve_travar_a_categoria_antes_da_transacao_na_correcao() throws Exception {
        // prova: a ordem da M-0049 · mata: escrever a linha e só então conferir a categoria
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = transacao(access, conta, estabelecimento());

        HttpResponse<String> r = exigirOrdem("categories", categoria, "transactions", id,
                corrigir(access, id, categoria));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    @Test
    void deve_travar_a_transacao_antes_da_regra() throws Exception {
        // prova: o lugar da regra na ordem, depois da transação · mata: aprender antes de escrever a linha
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String primeira = transacao(access, conta, loja);
        assertThat(corrigir(access, primeira, categoria(access)).enviar().statusCode()).isEqualTo(200);
        String id = transacao(access, conta, loja);

        HttpResponse<String> r = exigirOrdem("transactions", id, "category_rules", regraDe(loja),
                corrigir(access, id, MERCADO));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(regrasVivas(loja)).containsExactly(MERCADO);
    }

    @Test
    void nao_deve_esperar_quem_tambem_so_usa_a_categoria() throws Exception {
        // prova: a correção segura a categoria com trava compartilhada, e o aprendizado não a troca por outra · mata:
        // «for update» na categoria, na correção ou no aprendizado (duas correções juntas viram deadlock)
        String access = entrar();
        String conta = conta(access);
        String categoria = categoria(access);
        String id = transacao(access, conta, estabelecimento());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection outra = banco.getConnection()) {
            outra.setAutoCommit(false);
            sql(outra, "select 1 from categories where id = '" + categoria + "' for share");
            try {
                Future<HttpResponse<String>> r = pool.submit(corrigir(access, id, categoria)::enviar);
                Awaits.PADRAO.until(() -> r.isDone() || esperandoTrava() >= 1);
                assertThat(esperandoTrava()).as("a correção esperou a categoria").isZero();
                assertThat(r.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            } finally {
                outra.rollback();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- contra a exclusão da categoria ----------------------------------------------------------------------------

    @Test
    void nao_deve_gravar_nem_ensinar_a_categoria_que_esta_sendo_excluida() throws Exception {
        // prova: exclusão primeiro · mata: conferir a categoria sem trava (regra viva de categoria excluída)
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String categoria = categoria(access);
        String id = transacao(access, conta, loja);

        List<HttpResponse<String>> r = emFila("before update", "categories", excluirCategoria(access, categoria),
                corrigir(access, id, categoria));

        assertThat(status(r)).containsExactly(204, 400);
        assertThat(r.get(1).body()).contains("\"field\":\"categoryId\"");
        assertThat(regrasVivas(loja)).isEmpty();
        assertThat(categoriaDe(id)).isNull();
    }

    @Test
    void deve_levar_a_regra_recem_aprendida_quando_a_exclusao_vem_atras_da_correcao() throws Exception {
        // prova: correção primeiro; a exclusão espera e leva regra e categoria · mata: exclusão que não espera a
        // correção em curso
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String categoria = categoria(access);
        String id = transacao(access, conta, loja);

        List<HttpResponse<String>> r = emFila("after insert", "category_rules", corrigir(access, id, categoria),
                excluirCategoria(access, categoria));

        assertThat(status(r)).containsExactly(200, 204);
        assertThat(regrasVivas(loja)).isEmpty();
        assertThat(categoriaDe(id)).isNull();
    }

    /** A transação está na categoria antiga e a regra aprendida aponta para ela: o caso em que as duas se cruzam. */
    private record Cruzamento(String access, String id, String loja, String antiga, String nova) {
    }

    private Cruzamento cruzamento() throws Exception {
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String antiga = categoria(access);
        String nova = categoria(access);
        String ensina = transacao(access, conta, loja);
        assertThat(corrigir(access, ensina, antiga).enviar().statusCode()).isEqualTo(200);
        // nasce pela regra, já na categoria antiga
        String id = transacao(access, conta, loja);
        assertThat(categoriaDe(id)).isEqualTo(antiga);
        return new Cruzamento(access, id, loja, antiga, nova);
    }

    @Test
    void deve_travar_a_transacao_antes_da_regra_tambem_na_exclusao_da_categoria() throws Exception {
        // prova: a exclusão segue a mesma ordem, transação e depois regra · mata: o ouvinte das regras antes do das
        // transações
        Cruzamento c = cruzamento();

        HttpResponse<String> r = exigirOrdem("transactions", c.id(), "category_rules", regraDe(c.loja()),
                excluirCategoria(c.access(), c.antiga()));

        assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
        assertThat(regrasVivas(c.loja())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nao_deve_haver_deadlock_entre_a_correcao_e_a_exclusao_da_categoria_antiga(boolean correcaoPrimeiro)
            throws Exception {
        // prova: os dois na fila da mesma transação, nas duas ordens · mata: a exclusão que trava a regra antes da
        // transação (deadlock e 500 quando a correção chega primeiro); 500 da regra excluída no «on conflict»
        Cruzamento c = cruzamento();
        Pedido correcao = corrigir(c.access(), c.id(), c.nova());
        Pedido exclusao = excluirCategoria(c.access(), c.antiga());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<HttpResponse<String>> r;
        try (Connection fora = banco.getConnection()) {
            fora.setAutoCommit(false);
            sql(fora, "select 1 from transactions where id = '" + c.id() + "' for no key update");
            Future<HttpResponse<String>> a;
            Future<HttpResponse<String>> b;
            try {
                a = pool.submit((correcaoPrimeiro ? correcao : exclusao)::enviar);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                b = pool.submit((correcaoPrimeiro ? exclusao : correcao)::enviar);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
            } finally {
                fora.rollback();
            }
            r = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        if (correcaoPrimeiro) {
            assertThat(status(r)).as(r.get(1).body()).containsExactly(200, 204);
            assertThat(categoriaDe(c.id())).isEqualTo(c.nova());
            assertThat(regrasVivas(c.loja())).containsExactly(c.nova());
        } else {
            assertThat(status(r)).as(r.get(1).body()).containsExactly(204, 409);
            assertThat(categoriaDe(c.id())).isNull();
            assertThat(regrasVivas(c.loja())).isEmpty();
        }
    }

    @Test
    void deve_nascer_com_a_regra_seguinte_quando_a_categoria_da_vencedora_esta_sendo_excluida() throws Exception {
        // prova: criação automática contra exclusão, exclusão primeiro · mata: motor sem trava (nasce na excluída);
        // escolher a regra e só depois travar (400 numa criação sem categoria, ou NONE com outra regra que serve)
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String categoria = categoria(access);
        regra(access, loja, categoria, 1);
        idDe(pedir("POST", REGRAS, "{\"matchField\":\"MERCHANT\",\"matchType\":\"CONTAINS\",\"pattern\":\"" + loja
                + "\",\"categoryId\":\"" + MERCADO + "\"}", access, null));

        List<HttpResponse<String>> r = emFila("before update", "categories", excluirCategoria(access, categoria),
                lancar(access, conta, loja));

        assertThat(status(r)).as(r.get(1).body()).containsExactly(204, 201);
        assertThat(r.get(1).body()).contains("\"categoryId\":\"" + MERCADO + "\"")
                .contains("\"categorySource\":\"RULE\"");
    }

    @Test
    void deve_soltar_a_categoria_automatica_quando_a_exclusao_vem_atras_do_lancamento() throws Exception {
        // prova: criação primeiro, a exclusão espera e solta a categoria · mata: categoria automática não gravada;
        // exclusão que não alcança a transação recém-criada. Aqui a chave estrangeira também segura a exclusão: o motor
        // sem trava só aparece no caso de cima
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String categoria = categoria(access);
        regra(access, loja, categoria, 1);

        List<HttpResponse<String>> r = emFila("before update", "accounts", lancar(access, conta, loja),
                excluirCategoria(access, categoria));

        assertThat(status(r)).as(r.get(1).body()).containsExactly(201, 204);
        assertThat(r.get(0).body()).contains("\"categoryId\":\"" + categoria + "\"");
        assertThat(categoriaDe(idDe(r.get(0)))).isNull();
    }

    // ---- a regra que muda de categoria enquanto a antiga é excluída --------------------------------------------------

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deve_ficar_com_a_regra_na_nova_quando_a_antiga_e_excluida_durante_a_troca(boolean correcaoPrimeiro)
            throws Exception {
        // prova: a transação corrigida está fora da categoria excluída, e as duas se cruzam só na linha da regra, nas
        // duas ordens · mata: exclusão que leva a regra já trocada; troca gravada na regra que a exclusão apaga; 409 ou
        // 500 da chave única
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String antiga = categoria(access);
        String nova = categoria(access);
        String id = transacao(access, conta, loja);
        String ensina = transacao(access, conta, loja);
        assertThat(corrigir(access, ensina, antiga).enviar().statusCode()).isEqualTo(200);
        Pedido correcao = corrigir(access, id, nova);
        Pedido exclusao = excluirCategoria(access, antiga);

        List<HttpResponse<String>> r = emFila("after update", "category_rules",
                correcaoPrimeiro ? correcao : exclusao, correcaoPrimeiro ? exclusao : correcao);

        assertThat(status(r)).as(r.get(0).body() + r.get(1).body())
                .containsExactlyElementsOf(correcaoPrimeiro ? List.of(200, 204) : List.of(204, 200));
        assertThat(regrasVivas(loja)).containsExactly(nova);
        assertThat(categoriaDe(id)).isEqualTo(nova);
        assertThat(categoriaDe(ensina)).isNull();
    }

    // ---- contra a edição da mesma transação --------------------------------------------------------------------------

    @Test
    void nao_deve_ensinar_quando_a_edicao_da_mesma_transacao_chega_primeiro() throws Exception {
        // prova: a correção que perde a versão na escrita não ensina · mata: aprender antes de a escrita pegar, fora da
        // transação de banco; correção que sobrescreve a edição
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String categoria = categoria(access);
        String id = transacao(access, conta, loja);
        Pedido edicao = () -> pedir("PATCH", TRANSACOES + "/" + id, "{\"notes\":\"Teste\"}", access, "\"0\"");

        List<HttpResponse<String>> r = emFila("before update", "transactions", edicao,
                corrigir(access, id, categoria));

        assertThat(status(r)).as(r.get(1).body()).containsExactly(200, 409);
        assertThat(categoriaDe(id)).isNull();
        assertThat(regrasVivas(loja)).isEmpty();
    }

    // ---- 20 threads × 5 (B9) ----------------------------------------------------------------------------------------

    @RepeatedTest(5)
    void deve_manter_uma_regra_com_vinte_correcoes_do_mesmo_estabelecimento() throws Exception {
        // prova: B9 · mata: regra repetida; deadlock; 409 da chave única vazando para a correção
        String access = entrar();
        String conta = conta(access);
        String loja = estabelecimento();
        String a = categoria(access);
        String b = categoria(access);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            ids.add(transacao(access, conta, loja));
        }
        List<Pedido> pedidos = IntStream.range(0, THREADS)
                .mapToObj(i -> corrigir(access, ids.get(i), i % 2 == 0 ? a : b)).toList();

        assertThat(status(juntos(pedidos))).containsOnly(200);

        assertThat(regrasVivas(loja)).singleElement().isIn(a, b);
    }
}
