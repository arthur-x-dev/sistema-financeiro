package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.Repo;
import io.restassured.response.Response;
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
import org.yaml.snakeyaml.Yaml;

/** M-0049: o lançamento manual de ponta a ponta, contra o contrato. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class TransacoesE2E {

    private static final String ROTA = "/api/v1/transactions";
    private static final String CONTAS = "/api/v1/accounts";
    private static final String CATEGORIAS = "/api/v1/categories";
    /** As do sistema, com id fixo na V11. */
    private static final String ALIMENTACAO = "01940000-0000-7000-8000-000000000001";
    private static final String SALARIO = "01940000-0000-7000-8000-000000000013";
    private static final String TRANSFERENCIA = "01940000-0000-7000-8000-000000000017";

    @Autowired
    JdbcTemplate jdbc;

    private record Sessao(UUID usuario, String access) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), r.jsonPath().getString("accessToken"));
    }

    private static Map<String, Object> dinheiro(String valor) {
        return Map.of("amount", valor, "currency", "BRL");
    }

    private static Response enviar(ApiClient api, Sessao s, String metodo, String caminho, Map<String, Object> corpo,
            String etag) {
        var pedido = api.requisicao().header("Authorization", "Bearer " + s.access());
        if (etag != null) {
            pedido = pedido.header("If-Match", etag);
        }
        if (corpo != null) {
            pedido = pedido.contentType("application/json").body(Cadastros.json(corpo));
        }
        return pedido.request(metodo, caminho);
    }

    private static Response ler(ApiClient api, Sessao s, String caminho) {
        return enviar(api, s, "GET", caminho, null, null);
    }

    private static String criado(ApiClient api, Sessao s, String rota, Map<String, Object> corpo) {
        Response r = enviar(api, s, "POST", rota, corpo, null);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static String conta(ApiClient api, Sessao s) {
        return criado(api, s, CONTAS, Map.of("type", "CHECKING", "name", "Teste",
                "openingBalance", dinheiro("100.00")));
    }

    private static String categoria(ApiClient api, Sessao s) {
        return criado(api, s, CATEGORIAS, Map.of("name", "Teste " + UUID.randomUUID(), "kind", "EXPENSE"));
    }

    private static Map<String, Object> corpo(Object conta, String valor, String direcao, Object... extras) {
        Map<String, Object> corpo = new LinkedHashMap<>(Map.of("accountId", conta, "amount", dinheiro(valor),
                "direction", direcao, "bookedAt", "2026-01-10T12:00:00Z", "description", "Teste Compra"));
        for (int i = 0; i < extras.length; i += 2) {
            corpo.put((String) extras[i], extras[i + 1]);
        }
        return corpo;
    }

    private static String saldo(ApiClient api, Sessao s, String conta) {
        return ler(api, s, CONTAS + "/" + conta).jsonPath().getString("balance.amount");
    }

    private int transacoesDe(Sessao s) {
        return jdbc.queryForObject("select count(*) from transactions where user_id = ?", Integer.class, s.usuario());
    }

    private List<Map<String, Object>> trilha(String id) {
        return jdbc.queryForList("select action, actor_user_id, details::text as detalhes from audit_log "
                + "where entity_type = 'transaction' and entity_id = cast(? as uuid) order by id", id);
    }

    @Test
    void deve_lancar_mover_o_saldo_e_esconder_a_transacao_de_outro_usuario(ApiClient api, CapturedOutput log) {
        // prova: 201, saldo, versão da conta parada, 404 para B e a trilha sem valor · mata: saldo parado; lançamento
        // que sobe a versão da conta; 403 para B; texto na trilha ou no log
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String conta = conta(api, a);

        Response r = enviar(api, a, "POST", ROTA, corpo(conta, "30.00", "DEBIT", "merchantName", "Teste Zuleica",
                "notes", "test-nota-reservada", "international", true), null);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String id = r.jsonPath().getString("id");
        assertThat(r.jsonPath().getString("status")).isEqualTo("POSTED");
        assertThat(r.jsonPath().getString("origin")).isEqualTo("MANUAL");
        assertThat(r.jsonPath().getString("categorySource")).isEqualTo("NONE");
        assertThat(r.jsonPath().getBoolean("international")).isTrue();
        Response lida = ler(api, a, ROTA + "/" + id);
        assertThat(lida.header("ETag")).isEqualTo("\"0\"");
        assertThat(lida.asString()).isEqualTo(r.asString());
        assertThat(saldo(api, a, conta)).isEqualTo("70.00");
        assertThat(ler(api, a, CONTAS + "/" + conta).header("ETag")).isEqualTo("\"0\"");
        ProblemaHttp.exige(ler(api, b, ROTA + "/" + id), 404, "not-found", ROTA + "/" + id);
        assertThat(trilha(id)).singleElement().satisfies(linha -> {
            assertThat(linha.get("action")).isEqualTo("TRANSACTION_CREATED");
            assertThat(linha.get("actor_user_id")).isEqualTo(a.usuario());
            assertThat((String) linha.get("detalhes")).doesNotContain("Zuleica", "30.00", "test-nota", "Compra");
        });
        assertThat(log.getAll()).doesNotContain("Zuleica", "test-nota-reservada");
    }

    @Test
    void deve_desfazer_e_reaplicar_no_saldo_a_cada_troca_e_desfazer_na_exclusao(ApiClient api) {
        // prova: PATCH de conta, valor, direção e data, ETag e DELETE · mata: aplicar sem desfazer; conta antiga
        // esquecida; campo não gravado; version parada; delete físico; segunda exclusão 204
        Sessao s = entrar(api);
        String a = conta(api, s);
        String b = conta(api, s);
        String id = criado(api, s, ROTA, corpo(a, "30.00", "DEBIT", "merchantName", "Teste Loja", "notes", "Teste"));
        String uma = ROTA + "/" + id;

        assertThat(enviar(api, s, "PATCH", uma, Map.of("amount", dinheiro("45.00")), "\"0\"").statusCode())
                .isEqualTo(200);
        assertThat(saldo(api, s, a)).isEqualTo("55.00");

        assertThat(enviar(api, s, "PATCH", uma, Map.of("direction", "CREDIT"), "\"1\"").statusCode()).isEqualTo(200);
        assertThat(saldo(api, s, a)).isEqualTo("145.00");

        Map<String, Object> mudanca = new LinkedHashMap<>();
        mudanca.put("accountId", b);
        mudanca.put("bookedAt", "2025-12-31T23:00:00-03:00");
        mudanca.put("merchantName", null);
        mudanca.put("notes", null);
        Response r = enviar(api, s, "PATCH", uma, mudanca, "\"2\"");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"3\"");
        assertThat(r.jsonPath().getString("accountId")).isEqualTo(b);
        assertThat(r.jsonPath().getString("bookedAt")).isEqualTo("2026-01-01T02:00:00Z");
        assertThat((Object) r.jsonPath().get("merchantName")).isNull();
        assertThat((Object) r.jsonPath().get("notes")).isNull();
        assertThat(ler(api, s, uma).asString()).isEqualTo(r.asString());
        assertThat(saldo(api, s, a)).isEqualTo("100.00");
        assertThat(saldo(api, s, b)).isEqualTo("145.00");

        ProblemaHttp.exige(enviar(api, s, "PATCH", uma, Map.of("amount", dinheiro("1.00")), "\"2\""), 409,
                "conflict", uma);
        assertThat(saldo(api, s, b)).isEqualTo("145.00");

        assertThat(enviar(api, s, "DELETE", uma, null, null).statusCode()).isEqualTo(204);
        assertThat(saldo(api, s, b)).isEqualTo("100.00");
        ProblemaHttp.exige(enviar(api, s, "DELETE", uma, null, null), 404, "not-found", uma);
        ProblemaHttp.exige(ler(api, s, uma), 404, "not-found", uma);
        ProblemaHttp.exige(enviar(api, s, "PATCH", uma, Map.of("notes", "Teste"), "\"3\""), 404, "not-found", uma);
        assertThat(saldo(api, s, b)).isEqualTo("100.00");
        assertThat(jdbc.queryForObject("select deleted_at is not null from transactions where id = cast(? as uuid)",
                Boolean.class, id)).isTrue();
        assertThat(trilha(id)).extracting(l -> l.get("action")).containsExactly("TRANSACTION_CREATED",
                "TRANSACTION_UPDATED", "TRANSACTION_UPDATED", "TRANSACTION_UPDATED", "TRANSACTION_DELETED");
    }

    @Test
    void deve_dar_a_mesma_recusa_para_a_conta_ou_categoria_alheia_excluida_ou_inexistente(ApiClient api) {
        // prova: id no corpo é 400 no campo com a mesma mensagem · mata: 404 ou 403; mensagem que revela que o id
        // existe; 500 de FK; conta ou categoria de outra pessoa aceita
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String minha = conta(api, a);
        String excluida = conta(api, a);
        assertThat(enviar(api, a, "DELETE", CONTAS + "/" + excluida, null, null).statusCode()).isEqualTo(204);
        String categoriaExcluida = categoria(api, a);
        assertThat(enviar(api, a, "DELETE", CATEGORIAS + "/" + categoriaExcluida, null, null).statusCode())
                .isEqualTo(204);
        String id = criado(api, a, ROTA, corpo(minha, "1.00", "DEBIT"));
        String deB = conta(api, b);
        String categoriaDeB = categoria(api, b);

        for (var caso : List.of(Map.entry("accountId", List.of(deB, excluida, UUID.randomUUID().toString())),
                Map.entry("categoryId", List.of(categoriaDeB, categoriaExcluida, UUID.randomUUID().toString())))) {
            java.util.Set<String> mensagens = new java.util.HashSet<>();
            for (String alvo : caso.getValue()) {
                Map<String, Object> novo = corpo(minha, "1.00", "DEBIT");
                novo.put(caso.getKey(), alvo);
                for (Response r : List.of(enviar(api, a, "POST", ROTA, novo, null),
                        enviar(api, a, "PATCH", ROTA + "/" + id, Map.of(caso.getKey(), alvo), "\"0\""))) {
                    assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
                    assertThat(r.jsonPath().getList("errors.field")).containsExactly(caso.getKey());
                    mensagens.add(r.jsonPath().getString("errors[0].message"));
                }
            }
            assertThat(mensagens).as("mensagens de %s", caso.getKey()).hasSize(1);
        }
        assertThat(transacoesDe(a)).isEqualTo(1);
        assertThat(saldo(api, a, minha)).isEqualTo("99.00");
        assertThat(saldo(api, b, deB)).isEqualTo("100.00");
    }

    @Test
    void deve_conferir_a_direcao_contra_o_kind_e_recusar_a_data_futura(ApiClient api) {
        // prova: G2 com as categorias do sistema e «futuro é 400» · mata: kind ignorado; TRANSFER no manual; data
        // futura gravada como efetivada
        Sessao s = entrar(api);
        String conta = conta(api, s);
        criado(api, s, ROTA, corpo(conta, "1.00", "DEBIT", "categoryId", ALIMENTACAO));
        criado(api, s, ROTA, corpo(conta, "1.00", "CREDIT", "categoryId", SALARIO));

        for (Map<String, Object> errado : List.of(corpo(conta, "1.00", "CREDIT", "categoryId", ALIMENTACAO),
                corpo(conta, "1.00", "DEBIT", "categoryId", SALARIO),
                corpo(conta, "1.00", "DEBIT", "categoryId", TRANSFERENCIA),
                corpo(conta, "1.00", "DEBIT", "bookedAt", "2100-01-01T12:00:00Z"))) {
            Response r = enviar(api, s, "POST", ROTA, errado, null);

            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(r.jsonPath().getList("errors.field"))
                    .containsExactly(errado.get("bookedAt").toString().startsWith("2100") ? "bookedAt" : "categoryId");
        }
        assertThat(transacoesDe(s)).isEqualTo(2);
        assertThat(saldo(api, s, conta)).isEqualTo("100.00");
    }

    @Test
    void deve_responder_400_na_data_que_o_calendario_nao_representa(ApiClient api) {
        // prova: ano extremo que o JSON aceita é 400 em bookedAt, no lançamento e na edição · mata: converter para o
        // dia do fuso antes de recusar (500)
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String id = criado(api, s, ROTA, corpo(conta, "1.00", "DEBIT"));

        // o ano de nove dígitos não é o date-time do contrato: o cliente vai sem o filtro, que barraria o envio
        ApiClient cru = ApiClient.semContrato(api.porta());

        for (String quando : List.of("+999999999-12-31T23:59:59-18:00", "-999999999-01-01T00:00:00+18:00")) {
            for (Response r : List.of(
                    enviar(cru, s, "POST", ROTA, corpo(conta, "1.00", "DEBIT", "bookedAt", quando), null),
                    enviar(cru, s, "PATCH", ROTA + "/" + id, Map.of("bookedAt", quando), "\"0\""))) {
                assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
                assertThat(r.jsonPath().getList("errors.field")).containsExactly("bookedAt");
            }
        }
        assertThat(transacoesDe(s)).isEqualTo(1);
        assertThat(saldo(api, s, conta)).isEqualTo("99.00");
    }

    @Test
    void deve_recusar_a_exclusao_da_conta_em_uso_e_liberar_quando_nao_sobra_transacao_viva(ApiClient api) {
        // prova: D9 para a conta · mata: sem ouvinte; contar também as apagadas; exclusão pela metade
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String id = criado(api, s, ROTA, corpo(conta, "1.00", "DEBIT"));
        String daConta = CONTAS + "/" + conta;

        ProblemaHttp.exige(enviar(api, s, "DELETE", daConta, null, null), 409, "conflict", daConta);
        assertThat(saldo(api, s, conta)).isEqualTo("99.00");

        assertThat(enviar(api, s, "DELETE", ROTA + "/" + id, null, null).statusCode()).isEqualTo(204);
        assertThat(enviar(api, s, "DELETE", daConta, null, null).statusCode()).isEqualTo(204);
    }

    @Test
    void deve_deixar_as_transacoes_sem_categoria_quando_ela_e_excluida(ApiClient api) {
        // prova: D9 para a categoria, com versão nova (G3) · mata: exclusão recusada; categoria morta na resposta;
        // versão parada (a ETag velha passaria); outra categoria solta junto
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String categoria = categoria(api, s);
        String id = criado(api, s, ROTA, corpo(conta, "1.00", "DEBIT", "categoryId", categoria));
        String outra = criado(api, s, ROTA, corpo(conta, "1.00", "DEBIT", "categoryId", ALIMENTACAO));
        assertThat(ler(api, s, ROTA + "/" + id).jsonPath().getString("categorySource")).isEqualTo("USER");

        assertThat(enviar(api, s, "DELETE", CATEGORIAS + "/" + categoria, null, null).statusCode()).isEqualTo(204);

        Response r = ler(api, s, ROTA + "/" + id);
        assertThat((Object) r.jsonPath().get("categoryId")).isNull();
        assertThat(r.jsonPath().getString("categorySource")).isEqualTo("NONE");
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        assertThat(ler(api, s, ROTA + "/" + outra).jsonPath().getString("categoryId")).isEqualTo(ALIMENTACAO);
        assertThat(saldo(api, s, conta)).isEqualTo("98.00");
    }

    @Test
    void deve_responder_409_quando_o_saldo_estoura_sem_gravar_nada(ApiClient api) {
        // prova: estouro do NUMERIC(19,4) é 409 · mata: 500; transação gravada sem o saldo; exclusão ou edição de
        // abertura que estouram em 500
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String id = criado(api, s, ROTA, corpo(conta, "10.00", "DEBIT"));
        jdbc.update("update accounts set balance = 999999999999999.00 where id = cast(? as uuid)", conta);
        String daConta = CONTAS + "/" + conta;

        ProblemaHttp.exige(enviar(api, s, "POST", ROTA, corpo(conta, "1.00", "CREDIT"), null), 409, "conflict", ROTA);
        ProblemaHttp.exige(enviar(api, s, "DELETE", ROTA + "/" + id, null, null), 409, "conflict", ROTA + "/" + id);
        ProblemaHttp.exige(enviar(api, s, "PATCH", ROTA + "/" + id, Map.of("direction", "CREDIT"), "\"0\""), 409,
                "conflict", ROTA + "/" + id);
        ProblemaHttp.exige(enviar(api, s, "PATCH", daConta, Map.of("openingBalance", dinheiro("200.00")), "\"0\""),
                409, "conflict", daConta);

        assertThat(transacoesDe(s)).isEqualTo(1);
        assertThat(ler(api, s, ROTA + "/" + id).header("ETag")).isEqualTo("\"0\"");
        assertThat(saldo(api, s, conta)).isEqualTo("999999999999999.00");
    }

    @Test
    void deve_desfazer_a_linha_quando_o_saldo_nao_pode_ser_gravado(ApiClient api) {
        // prova: lançamento e saldo na mesma transação de banco · mata: duas transações; a falha engolida
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String id = criado(api, s, ROTA, corpo(conta, "10.00", "DEBIT"));
        String antes = ler(api, s, ROTA + "/" + id).asString();
        jdbc.execute("create or replace function test_falha_saldo() returns trigger language plpgsql as "
                + "$f$ begin raise exception 'test-falha-do-saldo'; end $f$");
        jdbc.execute("create trigger test_falha_saldo before update of balance on accounts for each row "
                + "when (old.id = '" + UUID.fromString(conta) + "') execute function test_falha_saldo()");
        try {
            ApiClient cru = ApiClient.semContrato(api.porta());

            assertThat(enviar(cru, s, "POST", ROTA, corpo(conta, "5.00", "DEBIT"), null).statusCode()).isEqualTo(500);
            assertThat(enviar(cru, s, "PATCH", ROTA + "/" + id, Map.of("amount", dinheiro("20.00")), "\"0\"")
                    .statusCode()).isEqualTo(500);
            assertThat(enviar(cru, s, "DELETE", ROTA + "/" + id, null, null).statusCode()).isEqualTo(500);
        } finally {
            jdbc.execute("drop trigger test_falha_saldo on accounts");
        }

        assertThat(transacoesDe(s)).isEqualTo(1);
        assertThat(ler(api, s, ROTA + "/" + id).asString()).isEqualTo(antes);
        assertThat(saldo(api, s, conta)).isEqualTo("90.00");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_aceitar_na_propria_rota_o_exemplo_de_criacao_publicado(ApiClient api) {
        // prova: o exemplo do contrato é aceito, trocada só a conta · mata: exemplo com categoria inventada, data
        // futura, moeda ou campo que a rota recusa
        Map<String, Object> no = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        for (String chave : List.of("paths", ROTA, "post", "requestBody", "content", "application/json", "examples")) {
            no = (Map<String, Object>) no.get(chave);
            assertThat(no).as("api.yml sem %s", chave).isNotNull();
        }
        Map<String, Object> exemplo = new LinkedHashMap<>((Map<String, Object>) ((Map<String, Object>) no.values()
                .iterator().next()).get("value"));
        Sessao s = entrar(api);
        exemplo.put("accountId", conta(api, s));

        Response r = enviar(api, s, "POST", ROTA, exemplo, null);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    }
}
