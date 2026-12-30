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

/** M-0050, B18: a listagem faz o mesmo número de comandos com 1 ou com 50 itens, e no máximo 3. */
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

    /** Cada transação com a sua categoria: um comando por categoria apareceria na conta. */
    private void semear() {
        OffsetDateTime agora = OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);
        for (int i = 0; i < SEMEADAS; i++) {
            UUID categoria = UUID.randomUUID();
            jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                    + "values (?, ?, ?, 'EXPENSE', ?, ?, 0)", categoria, usuario, "test-b18-" + i, agora, agora);
            jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                    + "booked_at, description, category_id, category_source, origin, international, created_at, "
                    + "updated_at, version) values (?, ?, cast(? as uuid), 10, 'BRL', 'DEBIT', 'POSTED', ?, "
                    + "'test-b18', ?, 'USER', 'MANUAL', false, ?, ?, 0)", UUID.randomUUID(), usuario, conta,
                    agora.minusMinutes(i), categoria, agora, agora);
            umaCategoria = categoria.toString();
        }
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
        // de categoria ou de conta; fuso lido por item ou duas vezes com filtro; posse do id filtrado conferida antes
        semear();
        Map<String, String> dias = Map.of("from", "2026-01-01", "to", "2026-01-31");
        Map<String, String> tudo = Map.of("from", "2026-01-01", "to", "2026-01-31", "accountId", conta,
                "minAmount", "1", "maxAmount", "100", "q", "b18", "status", "POSTED", "direction", "DEBIT");

        for (Map<String, String> filtros : List.of(Map.<String, String>of(), dias, tudo)) {
            List<Integer> comandos = new ArrayList<>();
            for (int tamanho : new int[] {1, 50}) {
                Map<String, String> parametros = new java.util.HashMap<>(filtros);
                parametros.put("size", String.valueOf(tamanho));
                Medida medida = medir(ROTA, parametros);
                assertThat(medida.resposta().jsonPath().getList("content")).hasSize(tamanho);
                assertThat(new HashSet<>(medida.resposta().jsonPath().getList("content.categoryId")))
                        .doesNotContainNull().hasSize(tamanho);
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
}
