package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0055: parcelas e lançamento futuro de ponta a ponta. O job fica desligado aqui ({@code EfetivacaoIT}). */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class ParcelasE2E {

    private static final String ROTA = "/api/v1/transactions";
    private static final String CONTAS = "/api/v1/accounts";
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private record Sessao(UUID usuario, String access, String conta) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        String access = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");
        Sessao semConta = new Sessao(UUID.fromString(c.jsonPath().getString("id")), access, null);
        Response conta = pedido(api, semConta).contentType("application/json").body(Cadastros.json(Map.of(
                "type", "CHECKING", "name", "Teste",
                "openingBalance", Map.of("amount", "100.00", "currency", "BRL")))).post(CONTAS);
        assertThat(conta.statusCode()).as(conta.asString()).isEqualTo(201);
        return new Sessao(semConta.usuario(), access, conta.jsonPath().getString("id"));
    }

    private static RequestSpecification pedido(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    /** Meio-dia em São Paulo, daqui a {@code meses}. */
    private String dia(int meses) {
        return LocalDate.ofInstant(relogio.instant(), SAO_PAULO).plusMonths(meses).atTime(12, 0).atZone(SAO_PAULO)
                .toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static Map<String, Object> corpo(Sessao s, String valor, String quando, Integer parcelas) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("accountId", s.conta());
        corpo.put("amount", Map.of("amount", valor, "currency", "BRL"));
        corpo.put("direction", "DEBIT");
        corpo.put("bookedAt", quando);
        corpo.put("description", "test-descricao-reservada");
        if (parcelas != null) {
            corpo.put("installments", parcelas);
        }
        return corpo;
    }

    private static Response lancar(ApiClient api, Sessao s, Map<String, Object> corpo) {
        return pedido(api, s).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static Response lancado(ApiClient api, Sessao s, Map<String, Object> corpo) {
        Response r = lancar(api, s, corpo);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r;
    }

    private static Response editar(ApiClient api, Sessao s, String id, int versao, Map<String, Object> corpo) {
        Response r = pedido(api, s).header("If-Match", "\"" + versao + "\"").contentType("application/json")
                .body(Cadastros.json(corpo)).patch(ROTA + "/" + id);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r;
    }

    private static String saldo(ApiClient api, Sessao s) {
        return pedido(api, s).get(CONTAS + "/" + s.conta()).jsonPath().getString("balance.amount");
    }

    private int linhas(Sessao s) {
        return jdbc.queryForObject("select count(*) from transactions where user_id = ?", Integer.class, s.usuario());
    }

    @Test
    void deve_parcelar_mostrar_as_parcelas_na_busca_e_tirar_do_saldo_so_a_de_hoje(ApiClient api,
            CapturedOutput saida) {
        // prova: criação, colunas, filtros de situação, período e tag, trilha e log · mata: colunas de parcela sem
        // gravar ou fora da busca; pendente no saldo; tag só na primeira; valor ou texto em trilha e log
        Sessao s = entrar(api);
        Map<String, Object> corpo = corpo(s, "100.00", dia(0), 3);
        corpo.put("tags", List.of("Viagem"));

        Response r = lancado(api, s, corpo);

        String grupo = r.jsonPath().getString("installmentGroupId");
        assertThat(grupo).isNotNull();
        assertThat(r.jsonPath().getInt("installmentNumber")).isEqualTo(1);
        assertThat(r.jsonPath().getInt("installmentTotal")).isEqualTo(3);
        assertThat(r.jsonPath().getString("amount.amount")).isEqualTo("33.34");
        assertThat(r.jsonPath().getString("status")).isEqualTo("POSTED");
        assertThat(saldo(api, s)).isEqualTo("66.66");
        Response pendentes = pedido(api, s).queryParam("status", "PENDING").queryParam("sort", "bookedAt,asc")
                .get(ROTA);
        assertThat(pendentes.jsonPath().getList("content.installmentNumber", Integer.class)).containsExactly(2, 3);
        assertThat(pendentes.jsonPath().getList("content.installmentGroupId")).containsOnly(grupo);
        assertThat(pendentes.jsonPath().getList("content.amount.amount")).containsOnly("33.33");
        String proximoMes = LocalDate.ofInstant(relogio.instant(), SAO_PAULO).plusMonths(1).toString();
        assertThat(pedido(api, s).queryParam("from", proximoMes).queryParam("to", proximoMes).get(ROTA).jsonPath()
                .getList("content.installmentNumber", Integer.class)).containsExactly(2);
        assertThat(pedido(api, s).queryParam("tag", "viagem").get(ROTA).jsonPath().getInt("page.totalElements"))
                .isEqualTo(3);
        List<String> trilha = jdbc.queryForList("select concat_ws(' ', action, entity_id, details) from audit_log "
                + "where actor_user_id = ? and action like 'TRANSACTION%'", String.class, s.usuario());
        assertThat(trilha).hasSize(3).allSatisfy(linha -> assertThat(linha).doesNotContain("reservada", "33.3",
                "100.00"));
        assertThat(saida.getAll()).doesNotContain("test-descricao-reservada", "33.34");
    }

    @Test
    void deve_manter_o_futuro_fora_do_saldo_e_recalcular_quando_a_data_muda(ApiClient api) {
        // prova: D8 de ponta a ponta, o status gravado pelo PATCH e a exclusão da pendente · mata: update sem o status;
        // pendente somada; exclusão da pendente devolvendo o que nunca entrou
        Sessao s = entrar(api);
        Response r = lancado(api, s, corpo(s, "30.00", dia(2), null));
        String id = r.jsonPath().getString("id");
        assertThat(r.jsonPath().getString("status")).isEqualTo("PENDING");
        assertThat(r.jsonPath().getString("installmentGroupId")).isNull();
        assertThat(saldo(api, s)).isEqualTo("100.00");

        assertThat(editar(api, s, id, 0, Map.of("bookedAt", dia(0))).jsonPath().getString("status"))
                .isEqualTo("POSTED");
        assertThat(saldo(api, s)).isEqualTo("70.00");
        editar(api, s, id, 1, Map.of("bookedAt", dia(1)));
        assertThat(pedido(api, s).get(ROTA + "/" + id).jsonPath().getString("status")).isEqualTo("PENDING");
        assertThat(saldo(api, s)).isEqualTo("100.00");
        editar(api, s, id, 2, Map.of("amount", Map.of("amount", "99.00", "currency", "BRL"), "direction", "CREDIT"));
        assertThat(saldo(api, s)).isEqualTo("100.00");
        assertThat(pedido(api, s).delete(ROTA + "/" + id).statusCode()).isEqualTo(204);
        assertThat(saldo(api, s)).isEqualTo("100.00");
    }

    @Test
    void deve_recusar_sem_gravar_nada_o_parcelamento_impossivel_e_o_saldo_que_estoura(ApiClient api) {
        // prova: as recusas de ponta a ponta · mata: check do banco em 500; teto ausente; parte das parcelas gravada
        // quando o saldo estoura
        Sessao s = entrar(api);
        for (Map.Entry<String, Map<String, Object>> caso : Map.of(
                "amount", corpo(s, "0.02", dia(0), 3),
                "bookedAt", corpo(s, "10.00", dia(61), null)).entrySet()) {
            Response r = lancar(api, s, caso.getValue());
            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(r.jsonPath().getList("errors.field")).containsExactly(caso.getKey());
        }
        jdbc.update("update accounts set balance = -999999999999999.00 where id = ?::uuid", s.conta());

        Response estouro = lancar(api, s, corpo(s, "10.00", dia(-3), 4));

        ProblemaHttp.exige(estouro, 409, "conflict", ROTA);
        assertThat(linhas(s)).isZero();
    }
}
