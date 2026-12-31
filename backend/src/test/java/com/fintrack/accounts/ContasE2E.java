package com.fintrack.accounts;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.accounts.application.port.in.BankAccount;
import com.fintrack.accounts.application.port.in.LinkBankAccounts;
import com.fintrack.accounts.application.port.in.LinkBankAccountsCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.Repo;
import io.restassured.response.Response;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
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

/** M-0047: contas de ponta a ponta, contra o contrato. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class ContasE2E {

    private static final String ROTA = "/api/v1/accounts";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LinkBankAccounts ligar;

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

    private static Map<String, Object> dinheiro(String valor, String moeda) {
        return Map.of("amount", valor, "currency", moeda);
    }

    private static Map<String, Object> corpo(String nome, String tipo, Object... extras) {
        Map<String, Object> corpo = new LinkedHashMap<>(Map.of("type", tipo, "name", nome,
                "openingBalance", dinheiro("100.00", "BRL")));
        for (int i = 0; i < extras.length; i += 2) {
            corpo.put((String) extras[i], extras[i + 1]);
        }
        return corpo;
    }

    private static Response criar(ApiClient api, Sessao s, Map<String, Object> corpo) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).contentType("application/json")
                .body(Cadastros.json(corpo)).post(ROTA);
    }

    private static String criada(ApiClient api, Sessao s, Map<String, Object> corpo) {
        Response r = criar(api, s, corpo);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Response ler(ApiClient api, Sessao s, String caminho) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).get(caminho);
    }

    private static Response editar(ApiClient api, Sessao s, String id, String etag, Map<String, Object> corpo) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).header("If-Match", etag)
                .contentType("application/json").body(Cadastros.json(corpo)).patch(ROTA + "/" + id);
    }

    private static Response excluir(ApiClient api, Sessao s, String id) {
        return api.requisicao().header("Authorization", "Bearer " + s.access()).delete(ROTA + "/" + id);
    }

    private int contasDe(Sessao s) {
        return jdbc.queryForObject("select count(*) from accounts where user_id = ?", Integer.class, s.usuario());
    }

    private String instituicao(String nome) {
        return jdbc.queryForObject("select id::text from institutions where name = ?", String.class, nome);
    }

    private List<Map<String, Object>> trilha(String id) {
        return jdbc.queryForList("select action, actor_user_id, details::text as detalhes from audit_log "
                + "where entity_type = 'account' and entity_id = cast(? as uuid) order by id", id);
    }

    @Test
    void deve_criar_ler_o_saldo_informado_e_esconder_a_conta_de_outro_usuario(ApiClient api, CapturedOutput log) {
        // prova: o «Pronto quando» da fase e a trilha sem valor · mata: saldo zerado; dono errado; 403 para B; nome ou
        // valor na trilha e no log
        Sessao a = entrar(api);
        Sessao b = entrar(api);

        String id = criada(api, a, corpo("Teste Zuleica", "CHECKING", "numberLast4", "0042",
                "institutionId", instituicao("Itaú")));
        Response r = ler(api, a, ROTA + "/" + id);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"0\"");
        assertThat(r.jsonPath().getMap("balance")).isEqualTo(dinheiro("100.00", "BRL"));
        assertThat(r.jsonPath().getMap("openingBalance")).isEqualTo(dinheiro("100.00", "BRL"));
        assertThat(r.jsonPath().getString("numberLast4")).isEqualTo("0042");
        assertThat(r.jsonPath().getString("institutionId")).isEqualTo(instituicao("Itaú"));
        ProblemaHttp.exige(ler(api, b, ROTA + "/" + id), 404, "not-found", ROTA + "/" + id);
        assertThat(trilha(id)).singleElement().satisfies(linha -> {
            assertThat(linha.get("action")).isEqualTo("ACCOUNT_CREATED");
            assertThat(linha.get("actor_user_id")).isEqualTo(a.usuario());
            assertThat((String) linha.get("detalhes")).doesNotContain("Zuleica", "100.00", "0042");
        });
        assertThat(log.getAll()).doesNotContain("Zuleica");
    }

    @Test
    void deve_guardar_o_cartao_com_saldo_negativo_e_cada_moeda_nas_casas_dela(ApiClient api) {
        // prova: campos do cartão, saldo negativo e D4 · mata: dia ou limite não gravados; valor negativo recusado;
        // moeda fixa em BRL; duas casas para toda moeda
        Sessao s = entrar(api);
        String cartao = criada(api, s, corpo("Teste Cartão", "CREDIT_CARD", "openingBalance",
                dinheiro("-350.10", "BRL"), "creditLimit", dinheiro("5000.00", "BRL"), "closingDay", 31, "dueDay", 1));
        String iene = criada(api, s, corpo("Teste Iene", "CASH", "openingBalance", dinheiro("1500", "JPY")));

        Response r = ler(api, s, ROTA + "/" + cartao);
        assertThat(r.jsonPath().getMap("balance")).isEqualTo(dinheiro("-350.10", "BRL"));
        assertThat(r.jsonPath().getMap("creditLimit")).isEqualTo(dinheiro("5000.00", "BRL"));
        assertThat(r.jsonPath().getInt("closingDay")).isEqualTo(31);
        assertThat(r.jsonPath().getInt("dueDay")).isEqualTo(1);
        assertThat(ler(api, s, ROTA + "/" + iene).jsonPath().getMap("balance")).isEqualTo(dinheiro("1500", "JPY"));
    }

    @Test
    void deve_recusar_a_instituicao_inexistente_e_o_campo_de_cartao_sem_gravar(ApiClient api) {
        // prova: 400 no campo, nunca 500 de FK ou de CHECK · mata: sem a conferência no caso de uso
        Sessao s = entrar(api);

        for (Map.Entry<String, Object> extra : Map.<String, Object>of("institutionId", UUID.randomUUID().toString(),
                "closingDay", 5, "creditLimit", dinheiro("10.00", "BRL")).entrySet()) {
            Response r = criar(api, s, corpo("Teste", "CHECKING", extra.getKey(), extra.getValue()));

            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(r.jsonPath().getList("errors.field")).containsExactly(extra.getKey());
        }
        assertThat(contasDe(s)).isZero();
    }

    @Test
    void deve_deslocar_o_saldo_pela_diferenca_da_abertura_e_recusar_a_etag_velha(ApiClient api) {
        // prova: D7 e o lock · mata: balance = abertura nova (apaga o movimento); version não sobe; gravar por cima;
        // null não limpa
        Sessao s = entrar(api);
        String id = criada(api, s, corpo("Teste", "CHECKING", "numberLast4", "0042",
                "institutionId", instituicao("Nubank")));
        // o movimento de saldo é da M-0049: aqui ele é simulado direto no banco, sem subir a versão
        jdbc.update("update accounts set balance = balance + 25.50 where id = cast(? as uuid)", id);
        Map<String, Object> mudanca = new LinkedHashMap<>();
        mudanca.put("openingBalance", dinheiro("70.00", "BRL"));
        mudanca.put("numberLast4", null);
        mudanca.put("institutionId", null);

        Response r = editar(api, s, id, "\"0\"", mudanca);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        assertThat(r.jsonPath().getMap("openingBalance")).isEqualTo(dinheiro("70.00", "BRL"));
        assertThat(r.jsonPath().getMap("balance")).isEqualTo(dinheiro("95.50", "BRL"));
        assertThat((Object) r.jsonPath().get("numberLast4")).isNull();
        assertThat((Object) r.jsonPath().get("institutionId")).isNull();
        assertThat(ler(api, s, ROTA + "/" + id).asString()).isEqualTo(r.asString());

        ProblemaHttp.exige(editar(api, s, id, "\"0\"", Map.of("name", "Teste Outra")), 409, "conflict",
                ROTA + "/" + id);
        assertThat(ler(api, s, ROTA + "/" + id).jsonPath().getString("name")).isEqualTo("Teste");
        assertThat(trilha(id)).extracting(l -> l.get("action"))
                .containsExactly("ACCOUNT_CREATED", "ACCOUNT_UPDATED");
    }

    @Test
    void deve_excluir_de_forma_logica_e_responder_404_dali_em_diante(ApiClient api) {
        // prova: soft delete e a segunda vez · mata: delete físico; 204 repetido; excluída ainda lida, editada ou
        // listada
        Sessao s = entrar(api);
        String id = criada(api, s, corpo("Teste", "SAVINGS"));
        String uma = ROTA + "/" + id;

        assertThat(excluir(api, s, id).statusCode()).isEqualTo(204);

        ProblemaHttp.exige(excluir(api, s, id), 404, "not-found", uma);
        ProblemaHttp.exige(ler(api, s, uma), 404, "not-found", uma);
        ProblemaHttp.exige(editar(api, s, id, "\"0\"", Map.of("name", "Teste Volta")), 404, "not-found", uma);
        assertThat(ler(api, s, ROTA).jsonPath().getList("content")).isEmpty();
        assertThat(jdbc.queryForObject("select deleted_at is not null from accounts where id = cast(? as uuid)",
                Boolean.class, id)).isTrue();
        assertThat(trilha(id)).extracting(l -> l.get("action"))
                .containsExactly("ACCOUNT_CREATED", "ACCOUNT_DELETED");
    }

    @Test
    void deve_listar_so_as_do_dono_com_filtro_ordem_paginas_e_desempate_por_id(ApiClient api) {
        // prova: filtro, as duas ordens, total e desempate · mata: total sem o filtro; ordem fixa; sem `, id` no order
        // by; a conta de outro na lista
        Sessao s = entrar(api);
        criar(api, entrar(api), corpo("teste-a", "CHECKING"));
        String c = criada(api, s, corpo("teste-c", "CHECKING"));
        String a = criada(api, s, corpo("teste-a", "SAVINGS"));
        String b1 = criada(api, s, corpo("teste-b", "CHECKING"));
        String b2 = criada(api, s, corpo("teste-b", "CHECKING"));
        List<String> bes = java.util.stream.Stream.of(b1, b2).sorted().toList();
        int hora = 0;
        for (String id : List.of(b2, c, a, b1)) {
            jdbc.update("update accounts set created_at = ? where id = cast(? as uuid)",
                    Timestamp.from(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(3600L * hora++)), id);
        }

        assertThat(ids(ler(api, s, ROTA))).containsExactly(a, bes.get(0), bes.get(1), c);
        assertThat(ids(ler(api, s, ROTA + "?sort=name,desc"))).containsExactly(c, bes.get(0), bes.get(1), a);
        assertThat(ids(ler(api, s, ROTA + "?sort=createdAt,desc"))).containsExactly(b1, a, c, b2);
        assertThat(ids(ler(api, s, ROTA + "?sort=createdAt,asc"))).containsExactly(b2, c, a, b1);
        Response pagina = ler(api, s, ROTA + "?type=CHECKING&size=2&page=1");
        assertThat(ids(pagina)).containsExactly(c);
        assertThat(pagina.jsonPath().getInt("page.totalElements")).isEqualTo(3);
        assertThat(pagina.jsonPath().getInt("page.totalPages")).isEqualTo(2);
    }

    private static List<String> ids(Response r) {
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r.jsonPath().getList("content.id", String.class);
    }

    @Test
    void deve_recusar_o_texto_hostil_com_400_e_nunca_500(ApiClient api) {
        // prova: U+0000 e surrogate solto não chegam ao banco · mata: 500 no nome
        Sessao s = entrar(api);

        for (String nome : List.of("a\\u0000", "a\\ud800")) {
            Response r = ApiClient.semContrato(api.porta()).requisicao()
                    .header("Authorization", "Bearer " + s.access()).contentType("application/json")
                    .body("{\"type\":\"CASH\",\"name\":\"" + nome
                            + "\",\"openingBalance\":{\"amount\":\"1.00\",\"currency\":\"BRL\"}}")
                    .post(ROTA);

            ProblemaHttp.exige(r, 400, "validation", ROTA);
        }
        assertThat(contasDe(s)).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_aceitar_na_propria_rota_o_exemplo_de_criacao_publicado(ApiClient api) {
        // prova: todo exemplo do contrato é aceito · mata: exemplo com institutionId inventado, número como dinheiro ou
        // campo de cartão em conta corrente
        Map<String, Object> no = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        for (String chave : List.of("paths", ROTA, "post", "requestBody", "content", "application/json")) {
            no = (Map<String, Object>) no.get(chave);
            assertThat(no).as("api.yml sem %s", chave).isNotNull();
        }
        Object exemplo = no.containsKey("example") ? no.get("example")
                : ((Map<String, Object>) ((Map<String, Object>) no.get("examples")).values().iterator().next())
                        .get("value");
        Sessao s = entrar(api);

        Response r = criar(api, s, (Map<String, Object>) exemplo);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select balance - opening_balance from accounts where user_id = ?",
                BigDecimal.class, s.usuario())).isEqualByComparingTo(BigDecimal.ZERO);
    }

    // M-0065: contas conectadas. A conexão é semeada no banco; quem a cria e sincroniza é de outras fichas.
    private UUID conexao(Sessao s) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into bank_connections (id, user_id, institution_id, provider, status, created_at, "
                + "updated_at, version) values (?, ?, cast(? as uuid), 'simulado', 'ACTIVE', now(), now(), 0)", id,
                s.usuario(), instituicao("Nubank"));
        return id;
    }

    private Map<String, UUID> entregar(Sessao s, UUID conexao, String saldo) {
        return ligar.link(new LinkBankAccountsCommand(s.usuario(), conexao,
                UUID.fromString(instituicao("Nubank")), List.of(new BankAccount("test-ext-1", AccountType.CHECKING,
                        "Teste do Banco", "0042", new CurrencyCode("BRL"), Money.of(saldo, "BRL")))));
    }

    @Test
    void deve_mostrar_a_conta_conectada_com_o_saldo_do_banco_fechando_com_as_efetivadas(ApiClient api) {
        // prova: o «Pronto quando» da fase, o campo novo e o 409 · mata: saldo do banco somado ao das transações;
        // abertura não ajustada; bankConnectionId ausente; externalId publicado; PATCH da abertura aceito
        Sessao s = entrar(api);
        String id = criada(api, s, corpo("Teste Manual", "CHECKING", "numberLast4", "0042",
                "institutionId", instituicao("Nubank")));
        assertThat((Object) ler(api, s, ROTA + "/" + id).jsonPath().get("bankConnectionId")).isNull();
        Response lancada = api.requisicao().header("Authorization", "Bearer " + s.access())
                .contentType("application/json")
                .body(Cadastros.json(Map.of("accountId", id, "amount", dinheiro("30.00", "BRL"), "direction", "DEBIT",
                        "bookedAt", "2026-01-10T12:00:00Z", "description", "Teste Compra")))
                .post("/api/v1/transactions");
        assertThat(lancada.statusCode()).as(lancada.asString()).isEqualTo(201);
        UUID conexao = conexao(s);

        assertThat(entregar(s, conexao, "500.00")).containsExactly(Map.entry("test-ext-1", UUID.fromString(id)));

        Response r = ler(api, s, ROTA + "/" + id);
        assertThat(r.jsonPath().getString("bankConnectionId")).isEqualTo(conexao.toString());
        assertThat(r.jsonPath().getMap("balance")).isEqualTo(dinheiro("500.00", "BRL"));
        assertThat(r.jsonPath().getMap("openingBalance")).isEqualTo(dinheiro("530.00", "BRL"));
        assertThat(r.asString()).doesNotContain("test-ext-1", "externalId");
        assertThat(jdbc.queryForObject("select a.balance - a.opening_balance - coalesce(sum(case t.direction when "
                + "'CREDIT' then t.amount else -t.amount end), 0) from accounts a left join transactions t on "
                + "t.account_id = a.id and t.status = 'POSTED' and t.deleted_at is null where a.id = cast(? as uuid) "
                + "group by a.id", BigDecimal.class, id)).isEqualByComparingTo(BigDecimal.ZERO);
        ProblemaHttp.exige(editar(api, s, id, "\"0\"", Map.of("openingBalance", dinheiro("530.00", "BRL"))), 409,
                "conflict", ROTA + "/" + id);
        assertThat(editar(api, s, id, "\"0\"", Map.of("name", "Teste Minha")).statusCode()).isEqualTo(200);
    }

    @Test
    void deve_excluir_a_conta_conectada_sem_transacao_e_nao_a_recriar(ApiClient api) {
        // prova: o DELETE não muda e a excluída não renasce · mata: 409 para conta conectada; conta nova na entrega
        // seguinte
        Sessao s = entrar(api);
        UUID conexao = conexao(s);
        String id = entregar(s, conexao, "10.00").get("test-ext-1").toString();

        assertThat(excluir(api, s, id).statusCode()).isEqualTo(204);

        assertThat(entregar(s, conexao, "20.00")).isEmpty();
        assertThat(ler(api, s, ROTA).jsonPath().getList("content")).isEmpty();
        assertThat(contasDe(s)).isEqualTo(1);
    }
}
