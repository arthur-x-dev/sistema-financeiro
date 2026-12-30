package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ContadorDeSql;
import com.fintrack.testsupport.IntegrationTest;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0050 e M-0053, B18: a listagem faz o mesmo número de comandos com 1 ou com 50 itens, e no máximo 3, também com as
 * tags.
 */
@IntegrationTest
@Import(ContadorDeSql.class)
@Tag("desempenho")
class ConsultasPorListagemIT {

    private static final String ROTA = "/api/v1/transactions";
    private static final int SEMEADAS = 60;

    @LocalServerPort
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ContadorDeSql contador;

    private UUID usuario;
    private String access;
    private String conta;
    private String umaCategoria;

    @BeforeEach
    void entrar() {
        contador.extras(0);
        ApiClient api = ApiClient.semContrato(porta);
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        usuario = UUID.fromString(c.jsonPath().getString("id"));
        access = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");
        Response nova = pedido().contentType("application/json").body(Cadastros.json(Map.of("type", "CASH", "name",
                "Teste", "openingBalance", Map.of("amount", "0.00", "currency", "BRL")))).post("/api/v1/accounts");
        assertThat(nova.statusCode()).as(nova.asString()).isEqualTo(201);
        conta = nova.jsonPath().getString("id");
    }

    private RequestSpecification pedido() {
        return ApiClient.semContrato(porta).requisicao().header("Authorization", "Bearer " + access);
    }

    /** Cada transação com a sua categoria e duas tags: um comando por item apareceria na conta. */
    private void semear() {
        OffsetDateTime agora = OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);
        UUID comum = tag("comum", agora);
        for (int i = 0; i < SEMEADAS; i++) {
            UUID categoria = UUID.randomUUID();
            UUID id = UUID.randomUUID();
            jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                    + "values (?, ?, ?, 'EXPENSE', ?, ?, 0)", categoria, usuario, "test-b18-" + i, agora, agora);
            jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                    + "booked_at, description, category_id, category_source, origin, international, created_at, "
                    + "updated_at, version) values (?, ?, cast(? as uuid), 10, 'BRL', 'DEBIT', 'POSTED', ?, "
                    + "'test-b18', ?, 'USER', 'MANUAL', false, ?, ?, 0)", id, usuario, conta,
                    agora.minusMinutes(i), categoria, agora, agora);
            for (UUID tag : List.of(comum, tag("propria-" + i, agora))) {
                jdbc.update("insert into transaction_tags (transaction_id, tag_id, user_id) values (?, ?, ?)", id, tag,
                        usuario);
            }
            umaCategoria = categoria.toString();
        }
    }

    private UUID tag(String nome, OffsetDateTime agora) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into tags (id, user_id, name, created_at, updated_at, version) values (?, ?, ?, ?, ?, 0)",
                id, usuario, nome, agora, agora);
        return id;
    }

    private record Medida(int comandos, Response resposta) {
    }

    private Medida medir(String caminho, Map<String, String> parametros) throws InterruptedException {
        contador.zerar();
        Response r = pedido().queryParams(parametros).get(caminho);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Medida(contador.doPedido(), r);
    }

    @Test
    void deve_contar_um_comando_a_mais_quando_o_pedido_faz_um_a_mais_e_deixar_a_autenticacao_de_fora()
            throws InterruptedException {
        // prova: o instrumento, numa listagem que já existe · mata: contador que não vê o JdbcTemplate (tudo zero, e
        // o teto passaria sempre); comando contado duas vezes; autenticação dentro da conta
        long antes = contador.total();
        int base = medir("/api/v1/accounts", Map.of()).comandos();
        long noTotal = contador.total() - antes;

        assertThat(base).isPositive();
        assertThat(noTotal - base).as("revogação e usuário ativo, fora da janela").isGreaterThanOrEqualTo(2);
        for (int aMais : new int[] {1, 3}) {
            contador.extras(aMais);
            assertThat(medir("/api/v1/accounts", Map.of()).comandos()).as("com %s a mais", aMais)
                    .isEqualTo(base + aMais);
        }
    }

    @Test
    void deve_listar_50_com_categoria_em_ate_3_comandos_e_no_mesmo_numero_que_1() throws InterruptedException {
        // prova: B18, sem filtro, com os dias (que leem o fuso) e com todos os filtros que aceitam as 60 · mata: N+1
        // de categoria, de conta ou de tag; join de tags que multiplica as linhas; fuso lido por item ou duas vezes com filtro; posse do id filtrado conferida antes
        semear();
        Map<String, String> dias = Map.of("from", "2026-01-01", "to", "2026-01-31");
        Map<String, String> tudo = Map.of("from", "2026-01-01", "to", "2026-01-31", "accountId", conta,
                "minAmount", "1", "maxAmount", "100", "q", "b18", "status", "POSTED", "direction", "DEBIT");
        Map<String, String> todos = new java.util.HashMap<>(tudo);
        todos.put("tag", "COMUM");

        for (Map<String, String> filtros : List.of(Map.<String, String>of(), dias, todos)) {
            List<Integer> comandos = new ArrayList<>();
            for (int tamanho : new int[] {1, 50}) {
                Map<String, String> parametros = new java.util.HashMap<>(filtros);
                parametros.put("size", String.valueOf(tamanho));
                Medida medida = medir(ROTA, parametros);
                assertThat(medida.resposta().jsonPath().getList("content")).hasSize(tamanho);
                assertThat(new HashSet<>(medida.resposta().jsonPath().getList("content.categoryId")))
                        .doesNotContainNull().hasSize(tamanho);
                List<List<String>> tags = medida.resposta().jsonPath().getList("content.tags");
                assertThat(tags).allSatisfy(t -> assertThat(t).hasSize(2).startsWith("comum"));
                assertThat(new HashSet<>(tags)).hasSize(tamanho);
                assertThat(medida.resposta().jsonPath().getInt("page.totalElements")).isEqualTo(SEMEADAS);
                comandos.add(medida.comandos());
            }
            assertThat(comandos.get(1)).as("comandos com %s: %s", filtros.keySet(), comandos)
                    .isEqualTo(comandos.get(0)).isBetween(2, 3);
        }
        Map<String, String> umaSo = Map.of("from", "2026-01-01", "to", "2026-01-31", "accountId", conta,
                "categoryId", umaCategoria);
        assertThat(medir(ROTA, umaSo).comandos()).as("conta, categoria e dias, com resultado").isBetween(2, 3);
    }

    @Test
    void deve_listar_as_tags_em_uso_no_mesmo_numero_de_comandos_com_1_ou_50() throws InterruptedException {
        // prova: GET /tags sem N+1 · mata: uma consulta por tag, para saber se está em uso
        semear();

        List<Integer> comandos = new ArrayList<>();
        for (int tamanho : new int[] {1, 50}) {
            Medida medida = medir("/api/v1/tags", Map.of("size", String.valueOf(tamanho)));
            assertThat(medida.resposta().jsonPath().getList("content")).hasSize(tamanho);
            assertThat(medida.resposta().jsonPath().getInt("page.totalElements")).isEqualTo(SEMEADAS + 1);
            comandos.add(medida.comandos());
        }
        assertThat(comandos.get(1)).as("comandos: %s", comandos).isEqualTo(comandos.get(0)).isBetween(1, 3);
    }
}
