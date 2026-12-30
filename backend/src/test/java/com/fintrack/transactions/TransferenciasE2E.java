package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.math.BigDecimal;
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

/** M-0054: transferir entre contas próprias, de ponta a ponta. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class TransferenciasE2E {

    private static final String ROTA = "/api/v1/transfers";
    private static final String TRANSACOES = "/api/v1/transactions";
    private static final String CONTAS = "/api/v1/accounts";
    /** «Transferência», do sistema. */
    private static final String CATEGORIA = "01940000-0000-7000-8000-000000000017";
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";

    @Autowired
    JdbcTemplate jdbc;

    private record Sessao(UUID usuario, String access, String de, String para) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        String access = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");
        Sessao semContas = new Sessao(UUID.fromString(c.jsonPath().getString("id")), access, null, null);
        return new Sessao(semContas.usuario(), access, conta(api, semContas, "BRL"), conta(api, semContas, "BRL"));
    }

    private static RequestSpecification pedido(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    private static String conta(ApiClient api, Sessao s, String moeda) {
        Response r = pedido(api, s).contentType("application/json").body(Cadastros.json(Map.of("type", "CHECKING",
                "name", "Teste", "openingBalance", Map.of("amount", "100.00", "currency", moeda)))).post(CONTAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Map<String, Object> corpo(String de, String para, String valor) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("fromAccountId", de);
        corpo.put("toAccountId", para);
        corpo.put("amount", Map.of("amount", valor, "currency", "BRL"));
        corpo.put("bookedAt", "2026-01-10T12:00:00Z");
        corpo.put("description", "test-descricao-reservada");
        return corpo;
    }

    private static Response transferir(ApiClient api, Sessao s, Map<String, Object> corpo) {
        return pedido(api, s).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static Response transferido(ApiClient api, Sessao s, String valor) {
        Response r = transferir(api, s, corpo(s.de(), s.para(), valor));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r;
    }

    private static Response ler(ApiClient api, Sessao s, String id) {
        return pedido(api, s).get(TRANSACOES + "/" + id);
    }

    private static Response apagar(ApiClient api, Sessao s, String id) {
        return pedido(api, s).delete(TRANSACOES + "/" + id);
    }

    private static String saldo(ApiClient api, Sessao s, String conta) {
        return pedido(api, s).get(CONTAS + "/" + conta).jsonPath().getString("balance.amount");
    }

    private static Response editar(ApiClient api, Sessao s, String id, String etag, Map<String, Object> corpo) {
        return pedido(api, s).header("If-Match", etag).contentType("application/json").body(Cadastros.json(corpo))
                .patch(TRANSACOES + "/" + id);
    }

    private int linhas(Sessao s) {
        return jdbc.queryForObject("select count(*) from transactions where user_id = ?", Integer.class, s.usuario());
    }

    @Test
    void deve_criar_o_par_mover_os_dois_saldos_e_mostrar_as_pernas_como_transferencia(ApiClient api,
            CapturedOutput saida) {
        // prova: o par de ponta a ponta, o que o banco guarda, a busca e a trilha · mata: transfer_group_id sem gravar
        // ou fora da leitura e da busca; categoria sem gravar; saldo de um lado só; valor ou texto na trilha e no log
        Sessao s = entrar(api);

        Response r = transferido(api, s, "30.00");

        assertThat(r.header("Location")).isNull();
        String grupo = r.jsonPath().getString("transferGroupId");
        String debito = r.jsonPath().getString("debit.id");
        String credito = r.jsonPath().getString("credit.id");
        assertThat(saldo(api, s, s.de())).isEqualTo("70.00");
        assertThat(saldo(api, s, s.para())).isEqualTo("130.00");
        for (Map.Entry<String, String> perna : Map.of(debito, "DEBIT", credito, "CREDIT").entrySet()) {
            Response lida = ler(api, s, perna.getKey());
            assertThat(lida.statusCode()).as(lida.asString()).isEqualTo(200);
            assertThat(lida.jsonPath().getString("direction")).isEqualTo(perna.getValue());
            assertThat(lida.jsonPath().getString("transferGroupId")).isEqualTo(grupo);
            assertThat(lida.jsonPath().getString("categoryId")).isEqualTo(CATEGORIA);
            assertThat(lida.jsonPath().getString("categorySource")).isEqualTo("USER");
            assertThat(lida.jsonPath().getString("status")).isEqualTo("POSTED");
            assertThat(lida.jsonPath().getString("amount.amount")).isEqualTo("30.00");
            assertThat(lida.jsonPath().getString("bookedAt")).isEqualTo("2026-01-10T12:00:00Z");
        }
        Response achadas = pedido(api, s).queryParam("categoryId", CATEGORIA).get(TRANSACOES);
        assertThat(achadas.jsonPath().getList("content.id")).containsExactlyInAnyOrder(debito, credito);
        assertThat(achadas.jsonPath().getList("content.transferGroupId")).containsOnly(grupo);
        assertThat(jdbc.queryForList("select distinct transfer_group_id::text from transactions where user_id = ?",
                String.class, s.usuario())).containsExactly(grupo);
        List<String> trilha = jdbc.queryForList("select concat_ws(' ', action, entity_type, entity_id, details) "
                + "from audit_log where actor_user_id = ? and action like 'TRANSACTION%'", String.class, s.usuario());
        assertThat(trilha).hasSize(2).allSatisfy(linha -> assertThat(linha).startsWith("TRANSACTION_CREATED transaction ")
                .doesNotContain("30.00", "reservada"));
        assertThat(saida.getAll()).doesNotContain("test-descricao-reservada");
        // o lançamento comum segue sem o campo
        Response comum = pedido(api, s).contentType("application/json").body(Cadastros.json(Map.of("accountId", s.de(),
                "amount", Map.of("amount", "1.00", "currency", "BRL"), "direction", "DEBIT",
                "bookedAt", "2026-01-10T12:00:00Z", "description", "Teste"))).post(TRANSACOES);
        assertThat(comum.statusCode()).as(comum.asString()).isEqualTo(201);
        assertThat(comum.jsonPath().<Object>get("transferGroupId")).isNull();
        assertThat(comum.asString()).doesNotContain("transferGroupId");
    }

    @Test
    void deve_recusar_a_conta_alheia_excluida_ou_inexistente_com_a_mesma_mensagem(ApiClient api) {
        // prova: nada revela de quem é o id, nos dois campos · mata: 404 ou 403; mensagem própria para a alheia ou a
        // excluída; busca da conta sem o dono; uma perna gravada
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String excluida = conta(api, a, "BRL");
        assertThat(pedido(api, a).delete(CONTAS + "/" + excluida).statusCode()).isEqualTo(204);

        for (String campo : List.of("fromAccountId", "toAccountId")) {
            List<String> mensagens = new java.util.ArrayList<>();
            for (String ruim : List.of(b.de(), excluida, UUID.randomUUID().toString())) {
                Map<String, Object> corpo = corpo(a.de(), a.para(), "1.00");
                corpo.put(campo, ruim);
                Response r = transferir(api, a, corpo);
                ProblemaHttp.exige(r, 400, "validation", ROTA);
                assertThat(r.jsonPath().getList("errors.field")).containsExactly(campo);
                mensagens.add(r.jsonPath().getString("errors[0].message"));
            }
            assertThat(mensagens).containsOnly(mensagens.get(0));
        }
        assertThat(linhas(a)).isZero();
        assertThat(saldo(api, a, a.de())).isEqualTo("100.00");
        assertThat(saldo(api, a, a.para())).isEqualTo("100.00");
        assertThat(saldo(api, b, b.de())).isEqualTo("100.00");
    }

    @Test
    void deve_recusar_no_campo_o_que_nao_e_uma_transferencia(ApiClient api) {
        // prova: D4, contas diferentes, valor e data · mata: cada uma das regras ausente; mensagem sem texto
        Sessao s = entrar(api);
        String dolar = conta(api, s, "USD");
        Map<Map<String, Object>, String> casos = new LinkedHashMap<>();
        casos.put(corpo(s.de(), s.de(), "1.00"), "toAccountId");
        casos.put(corpo(s.de(), dolar, "1.00"), "toAccountId");
        casos.put(corpo(dolar, s.de(), "1.00"), "amount");
        casos.put(corpo(s.de(), s.para(), "0.00"), "amount");
        casos.put(corpo(s.de(), s.para(), "-1.00"), "amount");
        for (String data : List.of("1899-12-31T12:00:00Z", "2999-01-01T12:00:00Z")) {
            Map<String, Object> corpo = corpo(s.de(), s.para(), "1.00");
            corpo.put("bookedAt", data);
            casos.put(corpo, "bookedAt");
        }

        casos.forEach((corpo, campo) -> {
            Response r = transferir(api, s, corpo);
            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(r.jsonPath().getList("errors.field")).as(corpo.toString()).containsExactly(campo);
            assertThat(r.jsonPath().getString("errors[0].message")).doesNotContain("validation.");
        });
        assertThat(linhas(s)).isZero();
        assertThat(saldo(api, s, s.de())).isEqualTo("100.00");
    }

    @Test
    void deve_responder_409_quando_um_dos_saldos_estoura_sem_gravar_nem_mover_o_outro(ApiClient api) {
        // prova: o par é uma transação de banco só, qualquer que seja a conta que vem antes · mata: 500; duas
        // transações de banco; o primeiro movimento ficando
        for (boolean destinoCheio : new boolean[] {true, false}) {
            Sessao s = entrar(api);
            String cheia = destinoCheio ? s.para() : s.de();
            String outra = destinoCheio ? s.de() : s.para();
            jdbc.update("update accounts set balance = ? where id = cast(? as uuid)",
                    new BigDecimal(destinoCheio ? "999999999999999.00" : "-999999999999999.00"), cheia);

            Response r = transferir(api, s, corpo(s.de(), s.para(), "1.00"));

            ProblemaHttp.exige(r, 409, "conflict", ROTA);
            assertThat(linhas(s)).isZero();
            assertThat(saldo(api, s, outra)).isEqualTo("100.00");
        }
    }

    @Test
    void deve_apagar_as_duas_ao_apagar_uma_e_devolver_os_saldos_uma_vez_so(ApiClient api) {
        // prova: pelas duas pontas, com a versão das duas, e a segunda vez é 404 · mata: apagar só a pedida; sem subir
        // a versão; a segunda exclusão desfazendo de novo; conta com perna apagada ainda «em uso»
        Sessao s = entrar(api);
        for (String ponta : List.of("debit.id", "credit.id")) {
            Response r = transferido(api, s, "30.00");
            String debito = r.jsonPath().getString("debit.id");
            String credito = r.jsonPath().getString("credit.id");

            assertThat(apagar(api, s, r.jsonPath().getString(ponta)).statusCode()).isEqualTo(204);

            for (String id : List.of(debito, credito)) {
                ProblemaHttp.exige(ler(api, s, id), 404, "not-found", TRANSACOES + "/" + id);
                ProblemaHttp.exige(apagar(api, s, id), 404, "not-found", TRANSACOES + "/" + id);
                assertThat(jdbc.queryForObject("select version from transactions where id = cast(? as uuid)",
                        Integer.class, id)).isEqualTo(1);
            }
            assertThat(saldo(api, s, s.de())).isEqualTo("100.00");
            assertThat(saldo(api, s, s.para())).isEqualTo("100.00");
        }
        assertThat(pedido(api, s).delete(CONTAS + "/" + s.de()).statusCode()).isEqualTo(204);
        assertThat(pedido(api, s).delete(CONTAS + "/" + s.para()).statusCode()).isEqualTo(204);
    }

    @Test
    void deve_dar_409_ao_que_muda_a_perna_e_aceitar_nota_e_tags_so_nela(ApiClient api) {
        // prova: PATCH e PUT de categoria na perna · mata: campo aceito; a parte permitida gravada junto do 409;
        // versão velha passando; nota e tags espelhadas na outra
        Sessao s = entrar(api);
        Response r = transferido(api, s, "30.00");
        String debito = r.jsonPath().getString("debit.id");
        String credito = r.jsonPath().getString("credit.id");
        String rota = TRANSACOES + "/" + debito;
        List<Map<String, Object>> recusados = List.of(Map.of("accountId", s.para()),
                Map.of("amount", Map.of("amount", "1.00", "currency", "BRL")), Map.of("direction", "CREDIT"),
                Map.of("bookedAt", "2026-01-09T12:00:00Z"), Map.of("description", "Teste Outra"),
                Map.of("merchantName", "Teste"), Map.of("categoryId", MERCADO), Map.of("international", true),
                Map.of("notes", "test-nota", "description", "Teste Outra"),
                Map.of("tags", List.of("test-tag"), "amount", Map.of("amount", "1.00", "currency", "BRL")));

        for (Map<String, Object> corpo : recusados) {
            ProblemaHttp.exige(editar(api, s, debito, "\"0\"", corpo), 409, "conflict", rota);
        }
        Response correcao = pedido(api, s).header("If-Match", "\"0\"").contentType("application/json")
                .body(Cadastros.json(Map.of("categoryId", MERCADO))).put(rota + "/category");
        ProblemaHttp.exige(correcao, 409, "conflict", rota + "/category");

        Response intacta = ler(api, s, debito);
        assertThat(intacta.jsonPath().getInt("version")).isZero();
        assertThat(intacta.jsonPath().getString("description")).isEqualTo("test-descricao-reservada");
        assertThat(intacta.jsonPath().<Object>get("notes")).isNull();
        assertThat(intacta.jsonPath().getList("tags")).isEmpty();

        Response editada = editar(api, s, debito, "\"0\"", Map.of("notes", "test-nota", "tags", List.of("test-tag")));
        assertThat(editada.statusCode()).as(editada.asString()).isEqualTo(200);
        assertThat(editada.jsonPath().getString("notes")).isEqualTo("test-nota");
        assertThat(editada.jsonPath().getList("tags")).containsExactly("test-tag");
        assertThat(editada.jsonPath().getString("transferGroupId"))
                .isEqualTo(r.jsonPath().getString("transferGroupId"));
        Response outra = ler(api, s, credito);
        assertThat(outra.jsonPath().getInt("version")).isZero();
        assertThat(outra.jsonPath().<Object>get("notes")).isNull();
        assertThat(outra.jsonPath().getList("tags")).isEmpty();
        ProblemaHttp.exige(editar(api, s, debito, "\"0\"", Map.of("notes", "test-velha")), 409, "conflict", rota);
        assertThat(saldo(api, s, s.de())).isEqualTo("70.00");
    }

    @Test
    void nao_deve_deixar_outra_pessoa_ler_apagar_nem_editar_a_transferencia(ApiClient api) {
        // prova: isolamento das duas pernas · mata: par achado sem o dono; 409 (que confirma a existência) no lugar do
        // 404
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String debito = transferido(api, a, "30.00").jsonPath().getString("debit.id");
        String rota = TRANSACOES + "/" + debito;

        ProblemaHttp.exige(ler(api, b, debito), 404, "not-found", rota);
        ProblemaHttp.exige(apagar(api, b, debito), 404, "not-found", rota);
        ProblemaHttp.exige(editar(api, b, debito, "\"0\"", Map.of("description", "Teste")), 404, "not-found", rota);
        assertThat(pedido(api, b).queryParam("categoryId", CATEGORIA).get(TRANSACOES).jsonPath().getList("content"))
                .isEmpty();
        assertThat(saldo(api, a, a.de())).isEqualTo("70.00");
        assertThat(saldo(api, a, a.para())).isEqualTo("130.00");
    }
}
