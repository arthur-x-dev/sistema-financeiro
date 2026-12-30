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
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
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

    private record Sessao(String access, String conta, String email) {

        Sessao(String access, String conta) {
            this(access, conta, null);
        }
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
        return new Sessao(access, conta.jsonPath().getString("id"), email);
    }

    private static String token(ApiClient api, Sessao s) {
        return api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", s.email(), "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login").jsonPath().getString("accessToken");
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
    void deve_gravar_cada_campo_editado_e_o_null_que_limpa(ApiClient api) {
        // prova: o que o 200 da edição diz é o que a leitura seguinte devolve · mata: coluna fora do UPDATE; null que
        // não limpa a coluna; frequência não gravada na rrule
        Sessao s = entrar(api);
        Response segunda = pedido(api, s).contentType("application/json").body(Cadastros.json(Map.of("type",
                "CHECKING", "name", "Outra", "openingBalance", Map.of("amount", "0.00", "currency", "BRL"))))
                .post(CONTAS);
        assertThat(segunda.statusCode()).as(segunda.asString()).isEqualTo(201);
        Map<String, Object> corpo = corpo(s, "test-antes", hoje().plusDays(10));
        corpo.put("merchantName", "test-loja-antes");
        corpo.put("categoryId", "01940000-0000-7000-8000-000000000002");
        corpo.put("endDate", hoje().plusYears(1).toString());
        String id = criada(api, s, corpo);

        Map<String, Object> tudo = new LinkedHashMap<>();
        tudo.put("accountId", segunda.jsonPath().getString("id"));
        tudo.put("amount", Map.of("amount", "45.00", "currency", "BRL"));
        tudo.put("description", "test-depois");
        tudo.put("merchantName", "test-loja-depois");
        tudo.put("categoryId", "01940000-0000-7000-8000-000000000003");
        tudo.put("frequency", "WEEKLY");
        tudo.put("endDate", hoje().plusYears(2).toString());
        Response editada = editar(api, s, id, "\"0\"", tudo);
        assertThat(editada.statusCode()).as(editada.asString()).isEqualTo(200);

        Response lida = pedido(api, s).get(ROTA);
        assertThat(lida.jsonPath().getMap("content[0]")).isEqualTo(editada.jsonPath().getMap("$"))
                .containsEntry("accountId", segunda.jsonPath().getString("id"))
                .containsEntry("description", "test-depois").containsEntry("merchantName", "test-loja-depois")
                .containsEntry("categoryId", "01940000-0000-7000-8000-000000000003")
                .containsEntry("frequency", "WEEKLY").containsEntry("nextDate", hoje().plusDays(10).toString())
                .containsEntry("endDate", hoje().plusYears(2).toString());

        Map<String, Object> limpos = new LinkedHashMap<>();
        limpos.put("merchantName", null);
        limpos.put("categoryId", null);
        limpos.put("endDate", null);
        assertThat(editar(api, s, id, "\"1\"", limpos).statusCode()).isEqualTo(200);

        assertThat(pedido(api, s).get(ROTA).jsonPath().getMap("content[0]"))
                .doesNotContainKeys("merchantName", "categoryId", "endDate");
    }

    @Test
    void deve_gravar_a_proxima_data_da_encerrada_que_volta_a_valer(ApiClient api) {
        // prova: a retomada chega ao banco, e o job não cria o intervalo · mata: next_occurrence fora do UPDATE
        Sessao s = entrar(api);
        LocalDate primeira = hoje();
        Map<String, Object> corpo = corpo(s, "test-retomada", primeira);
        corpo.put("endDate", primeira.toString());
        String id = criada(api, s, corpo);
        geracao.generateDue();
        assertThat(pedido(api, s).get(ROTA).jsonPath().getMap("content[0]")).doesNotContainKey("nextDate");

        Map<String, Object> semFim = new LinkedHashMap<>();
        semFim.put("endDate", null);
        relogio.avancar(Duration.ofDays(40));
        Sessao depois = new Sessao(token(api, s), s.conta());
        long versao = pedido(api, depois).get(ROTA).jsonPath().getLong("content[0].version");
        assertThat(editar(api, depois, id, "\"" + versao + "\"", semFim).statusCode()).isEqualTo(200);
        geracao.generateDue();

        assertThat(pedido(api, depois).get(ROTA).jsonPath().getString("content[0].nextDate"))
                .isEqualTo(primeira.plusMonths(2).toString());
        assertThat(ids(pedido(api, depois).get(TRANSACOES))).hasSize(1);
    }

    @Test
    void deve_responder_404_ao_editar_a_recorrencia_excluida(ApiClient api) {
        // prova: excluída é a que não existe · mata: leitura sem deleted_at (a edição dela responderia 409)
        Sessao s = entrar(api);
        String id = criada(api, s, corpo(s, "test-excluida", hoje().plusDays(10)));
        assertThat(pedido(api, s).delete(ROTA + "/" + id).statusCode()).isEqualTo(204);

        ProblemaHttp.exige(editar(api, s, id, "\"0\"", Map.of("description", "Outra")), 404, "not-found",
                ROTA + "/" + id);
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
    void deve_ordenar_de_tras_para_frente_e_desempatar_pelo_id(ApiClient api) {
        // prova: desc nos três campos, com o empate crescente pelo id · mata: desc ignorado; empate sem o id ou
        // decrescente
        Sessao s = entrar(api);
        String primeira = criada(api, s, corpo(s, "test-x", hoje().plusDays(10)));
        relogio.avancar(Duration.ofSeconds(1));
        String segunda = criada(api, s, corpo(s, "test-x", hoje().plusDays(10)));
        relogio.avancar(Duration.ofSeconds(1));
        String terceira = criada(api, s, corpo(s, "test-y", hoje().plusDays(20)));
        // gravada por último e com o menor id: sem o desempate, a ordem da tabela a poria depois das outras
        String menor = "00000000" + UUID.randomUUID().toString().substring(8);
        assertThat(jdbc.update("insert into recurrences (id, user_id, account_id, amount, currency, direction, "
                + "description, rrule, next_occurrence, created_at, updated_at, version) select cast(? as uuid), "
                + "user_id, account_id, amount, currency, direction, description, rrule, next_occurrence, created_at, "
                + "updated_at, version from recurrences where id = cast(? as uuid)", menor, primeira)).isEqualTo(1);

        assertThat(ids(pedido(api, s).get(ROTA))).containsExactly(menor, primeira, segunda, terceira);
        assertThat(ids(pedido(api, s).get(ROTA + "?sort=nextDate,desc")))
                .containsExactly(terceira, menor, primeira, segunda);
        assertThat(ids(pedido(api, s).get(ROTA + "?sort=description,desc")))
                .containsExactly(terceira, menor, primeira, segunda);
        assertThat(ids(pedido(api, s).get(ROTA + "?sort=createdAt,desc")))
                .containsExactly(terceira, segunda, menor, primeira);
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
