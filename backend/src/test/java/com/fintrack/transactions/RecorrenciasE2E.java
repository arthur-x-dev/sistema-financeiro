package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0056: as quatro rotas e o lançamento que a recorrência cria, de ponta a ponta. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class RecorrenciasE2E {

    private static final String ROTA = "/api/v1/recurrences";
    private static final String CONTAS = "/api/v1/accounts";
    private static final String TRANSACOES = "/api/v1/transactions";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    GenerateDueTransactions geracao;

    private record Sessao(String access, String conta) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        String access = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");
        Sessao semConta = new Sessao(access, null);
        Response conta = pedido(api, semConta).contentType("application/json").body(Cadastros.json(Map.of(
                "type", "CHECKING", "name", "Teste",
                "openingBalance", Map.of("amount", "100.00", "currency", "BRL")))).post(CONTAS);
        assertThat(conta.statusCode()).as(conta.asString()).isEqualTo(201);
        return new Sessao(access, conta.jsonPath().getString("id"));
    }

    private static RequestSpecification pedido(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    private LocalDate hoje() {
        return LocalDate.ofInstant(relogio.instant(), ZoneId.of("America/Sao_Paulo"));
    }

    private Map<String, Object> corpo(Sessao s, String descricao, LocalDate primeira) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("accountId", s.conta());
        corpo.put("amount", Map.of("amount", "30.00", "currency", "BRL"));
        corpo.put("direction", "DEBIT");
        corpo.put("description", descricao);
        corpo.put("frequency", "MONTHLY");
        corpo.put("startDate", primeira.toString());
        return corpo;
    }

    private static Response criar(ApiClient api, Sessao s, Map<String, Object> corpo) {
        return pedido(api, s).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static String criada(ApiClient api, Sessao s, Map<String, Object> corpo) {
        Response r = criar(api, s, corpo);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Response editar(ApiClient api, Sessao s, String id, String etag, Map<String, Object> corpo) {
        return pedido(api, s).contentType("application/json").header("If-Match", etag).body(Cadastros.json(corpo))
                .patch(ROTA + "/" + id);
    }

    private static List<String> ids(Response lista) {
        assertThat(lista.statusCode()).as(lista.asString()).isEqualTo(200);
        return lista.jsonPath().getList("content.id");
    }

    @Test
    void deve_cadastrar_lancar_no_dia_editar_e_excluir(ApiClient api, CapturedOutput saida) {
        // prova: o percurso inteiro dentro do contrato · mata: rota ausente; job sem ligação; recurrenceId fora da
        // resposta; editar o que já foi criado; excluir que apaga o lançado; texto ou valor no log
        Sessao s = entrar(api);
        LocalDate hoje = hoje();
        String id = criada(api, s, corpo(s, "test-descricao-da-recorrencia", hoje));
        assertThat(ids(pedido(api, s).get(TRANSACOES))).isEmpty();

        geracao.generateDue();

        Response lancadas = pedido(api, s).get(TRANSACOES);
        assertThat(ids(lancadas)).hasSize(1);
        assertThat(lancadas.jsonPath().getString("content[0].recurrenceId")).isEqualTo(id);
        assertThat(lancadas.jsonPath().getString("content[0].status")).isEqualTo("POSTED");
        String transacao = lancadas.jsonPath().getString("content[0].id");
        assertThat(pedido(api, s).get(CONTAS + "/" + s.conta()).jsonPath().getString("balance.amount"))
                .isEqualTo("70.00");

        Response lista = pedido(api, s).get(ROTA);
        assertThat(ids(lista)).containsExactly(id);
        assertThat(lista.jsonPath().getString("content[0].nextDate")).isEqualTo(hoje.plusMonths(1).toString());
        String etag = "\"" + lista.jsonPath().getLong("content[0].version") + "\"";
        Response editada = editar(api, s, id, etag,
                Map.of("amount", Map.of("amount", "45.00", "currency", "BRL")));
        assertThat(editada.statusCode()).as(editada.asString()).isEqualTo(200);
        assertThat(editada.header("ETag")).isNotEqualTo(etag);
        ProblemaHttp.exige(editar(api, s, id, etag, Map.of("description", "Outra")), 409, "conflict", ROTA + "/" + id);
        assertThat(pedido(api, s).get(TRANSACOES + "/" + transacao).jsonPath().getString("amount.amount"))
                .isEqualTo("30.00");

        assertThat(pedido(api, s).delete(ROTA + "/" + id).statusCode()).isEqualTo(204);
        ProblemaHttp.exige(pedido(api, s).delete(ROTA + "/" + id), 404, "not-found", ROTA + "/" + id);
        assertThat(ids(pedido(api, s).get(ROTA))).isEmpty();
        assertThat(pedido(api, s).get(TRANSACOES + "/" + transacao).statusCode()).isEqualTo(200);
        assertThat(saida.getAll()).doesNotContain("test-descricao-da-recorrencia");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = cast(? as uuid) and action in "
                + "('RECURRENCE_CREATED', 'RECURRENCE_UPDATED', 'RECURRENCE_DELETED') and coalesce(details::text, '') "
                + "not like '%45.00%' and coalesce(details::text, '') not like '%test-descricao%'", Integer.class, id))
                .isEqualTo(3);
    }

    @Test
    void nao_deve_deixar_outra_pessoa_ver_mudar_nem_usar(ApiClient api) {
        // prova: isolamento, o E2E 6 da fase · mata: lista, edição ou exclusão sem o dono; 403 no lugar de 404; conta
        // alheia aceita no corpo
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String id = criada(api, a, corpo(a, "test-de-a", hoje().plusDays(10)));

        assertThat(ids(pedido(api, b).get(ROTA))).isEmpty();
        ProblemaHttp.exige(editar(api, b, id, "\"0\"", Map.of("description", "Outra")), 404, "not-found",
                ROTA + "/" + id);
        ProblemaHttp.exige(pedido(api, b).delete(ROTA + "/" + id), 404, "not-found", ROTA + "/" + id);
        Response alheia = criar(api, b, corpo(a, "test-de-b", hoje().plusDays(10)));
        ProblemaHttp.exige(alheia, 400, "validation", ROTA);
        assertThat(alheia.jsonPath().getString("errors[0].field")).isEqualTo("accountId");

        assertThat(ids(pedido(api, a).get(ROTA))).containsExactly(id);
    }

    @Test
    void deve_paginar_e_ordenar_pela_proxima_data_e_pelo_nome(ApiClient api) {
        // prova: página, ordem padrão e desempate · mata: ordem invertida; sort ignorado; total errado
        Sessao s = entrar(api);
        String depois = criada(api, s, corpo(s, "test-a", hoje().plusDays(20)));
        String antes = criada(api, s, corpo(s, "test-b", hoje().plusDays(10)));

        assertThat(ids(pedido(api, s).get(ROTA))).containsExactly(antes, depois);
        assertThat(ids(pedido(api, s).get(ROTA + "?sort=description,asc"))).containsExactly(depois, antes);
        Response pagina = pedido(api, s).get(ROTA + "?size=1&page=1&sort=createdAt,asc");
        assertThat(ids(pagina)).containsExactly(antes);
        assertThat(pagina.jsonPath().getInt("page.totalElements")).isEqualTo(2);
    }

    @Test
    void deve_recusar_excluir_a_conta_com_recorrencia_viva(ApiClient api) {
        // prova: D9, recorrência é uso · mata: ouvinte sem olhar recorrência; recorrência excluída que ainda segura
        Sessao s = entrar(api);
        String id = criada(api, s, corpo(s, "test-uso", hoje().plusDays(10)));

        ProblemaHttp.exige(pedido(api, s).delete(CONTAS + "/" + s.conta()), 409, "conflict", CONTAS + "/" + s.conta());

        assertThat(pedido(api, s).delete(ROTA + "/" + id).statusCode()).isEqualTo(204);
        assertThat(pedido(api, s).delete(CONTAS + "/" + s.conta()).statusCode()).isEqualTo(204);
    }
}
