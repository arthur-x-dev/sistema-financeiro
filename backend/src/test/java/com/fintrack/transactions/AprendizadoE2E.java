package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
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

/** M-0052: a categorização na criação e o aprendizado pela correção, de ponta a ponta e contra o contrato. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class AprendizadoE2E {

    private static final String ROTA = "/api/v1/transactions";
    private static final String REGRAS = "/api/v1/category-rules";
    private static final String CATEGORIAS = "/api/v1/categories";
    /** As do sistema, com id fixo na V11. */
    private static final String ALIMENTACAO = "01940000-0000-7000-8000-000000000001";
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";
    private static final String SALARIO = "01940000-0000-7000-8000-000000000013";
    private static final String TRANSFERENCIA = "01940000-0000-7000-8000-000000000017";

    @Autowired
    JdbcTemplate jdbc;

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
        Sessao s = new Sessao(UUID.fromString(c.jsonPath().getString("id")), access, null);
        String conta = criado(api, s, "/api/v1/accounts", Map.of("type", "CHECKING", "name", "Teste",
                "openingBalance", dinheiro("100.00")));
        return new Sessao(s.usuario(), access, conta);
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

    private static String categoria(ApiClient api, Sessao s) {
        return criado(api, s, CATEGORIAS, Map.of("name", "Teste " + UUID.randomUUID(), "kind", "EXPENSE"));
    }

    /** {@code estabelecimento} nulo fica de fora do corpo. */
    private static Response lancar(ApiClient api, Sessao s, String direcao, String estabelecimento, String descricao,
            Object... extras) {
        Map<String, Object> corpo = new LinkedHashMap<>(Map.of("accountId", s.conta(), "amount", dinheiro("1.00"),
                "direction", direcao, "bookedAt", "2026-01-10T12:00:00Z", "description", descricao));
        if (estabelecimento != null) {
            corpo.put("merchantName", estabelecimento);
        }
        for (int i = 0; i < extras.length; i += 2) {
            corpo.put((String) extras[i], extras[i + 1]);
        }
        Response r = enviar(api, s, "POST", ROTA, corpo, null);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r;
    }

    private static Response corrigir(ApiClient api, Sessao s, String id, String categoria, String etag) {
        return enviar(api, s, "PUT", ROTA + "/" + id + "/category", Map.of("categoryId", categoria), etag);
    }

    private static void exigirCategoria(Response r, String categoria, String origem) {
        assertThat(r.jsonPath().getString("categoryId")).as(r.asString()).isEqualTo(categoria);
        assertThat(r.jsonPath().getString("categorySource")).as(r.asString()).isEqualTo(origem);
    }

    private static List<Map<String, Object>> regras(ApiClient api, Sessao s) {
        return ler(api, s, REGRAS + "?size=100").jsonPath().getList("content");
    }

    private static String regra(ApiClient api, Sessao s, String campo, String padrao, String categoria) {
        return criado(api, s, REGRAS, Map.of("matchField", campo, "matchType", "CONTAINS", "pattern", padrao,
                "categoryId", categoria));
    }

    @Test
    void deve_fazer_a_proxima_do_mesmo_estabelecimento_nascer_com_a_categoria_corrigida(ApiClient api,
            CapturedOutput log) {
        // prova: o «Pronto quando» e D10 · mata: não aprender; aprender a descrição; regra CONTAINS; recategorizar o
        // passado; categorySource USER ou RULE na aprendida; texto na trilha ou no log
        Sessao s = entrar(api);
        String antiga = lancar(api, s, "DEBIT", "Teste Zuleica", "Compra um").jsonPath().getString("id");
        String corrigida = lancar(api, s, "DEBIT", "Teste Zuleica", "Compra dois").jsonPath().getString("id");

        Response r = corrigir(api, s, corrigida, ALIMENTACAO, "\"0\"");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        exigirCategoria(r, ALIMENTACAO, "USER");
        assertThat(ler(api, s, ROTA + "/" + corrigida).asString()).isEqualTo(r.asString());

        exigirCategoria(lancar(api, s, "DEBIT", "  TESTE   zuleica ", "Outra compra"), ALIMENTACAO, "LEARNED");
        exigirCategoria(lancar(api, s, "DEBIT", "Teste Zuleica Filial", "Compra dois"), null, "NONE");
        exigirCategoria(lancar(api, s, "DEBIT", null, "Teste Zuleica"), null, "NONE");
        Response passada = ler(api, s, ROTA + "/" + antiga);
        exigirCategoria(passada, null, "NONE");
        assertThat(passada.header("ETag")).isEqualTo("\"0\"");

        assertThat(regras(api, s)).singleElement().satisfies(regra -> assertThat(regra)
                .containsEntry("matchField", "MERCHANT").containsEntry("matchType", "EQUALS")
                .containsEntry("pattern", "teste zuleica").containsEntry("categoryId", ALIMENTACAO)
                .containsEntry("priority", 100).containsEntry("source", "LEARNED"));
        assertThat(jdbc.queryForObject("select hit_count from category_rules where user_id = ?", Integer.class,
                s.usuario())).isZero();
        assertThat(jdbc.queryForList("select action || coalesce(details::text, '') from audit_log "
                + "where actor_user_id = ? and entity_type in ('transaction', 'category_rule') order by id",
                String.class, s.usuario()))
                .anyMatch(l -> l.startsWith("CATEGORY_RULE_CREATED"))
                .noneMatch(l -> l.toLowerCase(java.util.Locale.ROOT).contains("zuleica"));
        assertThat(log.getAll().toLowerCase(java.util.Locale.ROOT)).doesNotContain("zuleica");
    }

    @Test
    void deve_ensinar_a_descricao_inteira_sem_estabelecimento_e_trocar_a_regra_na_segunda_correcao(ApiClient api) {
        // prova: D10 sem estabelecimento e uma regra por condição · mata: não aprender sem estabelecimento; CONTAINS;
        // segunda regra ou 409 na segunda correção
        Sessao s = entrar(api);
        String primeira = lancar(api, s, "DEBIT", null, "Pix do João").jsonPath().getString("id");
        assertThat(corrigir(api, s, primeira, ALIMENTACAO, "\"0\"").statusCode()).isEqualTo(200);
        Object idDaRegra = regras(api, s).getFirst().get("id");

        exigirCategoria(lancar(api, s, "DEBIT", null, "PIX DO JOAO"), ALIMENTACAO, "LEARNED");
        exigirCategoria(lancar(api, s, "DEBIT", null, "Pix do João 2"), null, "NONE");

        String segunda = lancar(api, s, "DEBIT", null, "Pix do João").jsonPath().getString("id");
        assertThat(corrigir(api, s, segunda, MERCADO, "\"0\"").statusCode()).isEqualTo(200);

        assertThat(regras(api, s)).singleElement().satisfies(regra -> assertThat(regra)
                .containsEntry("id", idDaRegra).containsEntry("matchField", "DESCRIPTION")
                .containsEntry("matchType", "EQUALS").containsEntry("pattern", "pix do joao")
                .containsEntry("categoryId", MERCADO));
        exigirCategoria(lancar(api, s, "DEBIT", null, "pix do joão"), MERCADO, "LEARNED");
    }

    @Test
    void deve_manter_a_regra_da_pessoa_e_deixar_que_ela_venca(ApiClient api) {
        // prova: G1 da M-0051 e D10 · mata: a regra da pessoa sobrescrita pelo aprendizado; aprendida ao lado; RULE
        // trocado por LEARNED
        Sessao s = entrar(api);
        String daPessoa = criado(api, s, REGRAS, Map.of("matchField", "MERCHANT", "matchType", "EQUALS",
                "pattern", "padaria azul", "categoryId", ALIMENTACAO));
        Response nasceu = lancar(api, s, "DEBIT", "Padaria Azul", "Compra");
        exigirCategoria(nasceu, ALIMENTACAO, "RULE");

        Response r = corrigir(api, s, nasceu.jsonPath().getString("id"), MERCADO, "\"0\"");

        exigirCategoria(r, MERCADO, "USER");
        assertThat(regras(api, s)).singleElement().satisfies(regra -> assertThat(regra)
                .containsEntry("id", daPessoa).containsEntry("categoryId", ALIMENTACAO)
                .containsEntry("source", "USER").containsEntry("version", 0));
        exigirCategoria(lancar(api, s, "DEBIT", "Padaria Azul", "Compra"), ALIMENTACAO, "RULE");
    }

    @Test
    void deve_pular_a_regra_que_nao_serve_a_direcao(ApiClient api) {
        // prova: G3 da M-0051 na criação · mata: 400 de categoria-sentido na criação automática; categoria de receita
        // num débito; desistir na primeira
        Sessao s = entrar(api);
        regra(api, s, "DESCRIPTION", "firma azul exemplo", SALARIO);
        regra(api, s, "DESCRIPTION", "firma azul", ALIMENTACAO);

        exigirCategoria(lancar(api, s, "CREDIT", null, "Firma Azul Exemplo"), SALARIO, "RULE");
        exigirCategoria(lancar(api, s, "DEBIT", null, "Firma Azul Exemplo"), ALIMENTACAO, "RULE");
        exigirCategoria(lancar(api, s, "CREDIT", null, "Firma Azul"), null, "NONE");
    }

    @Test
    void nao_deve_ensinar_com_a_categoria_enviada_na_criacao_nem_pelo_patch(ApiClient api) {
        // prova: só o PUT ensina; a enviada é USER · mata: aprender na criação ou no PATCH; regra por cima da escolha
        Sessao s = entrar(api);
        regra(api, s, "MERCHANT", "padaria azul", MERCADO);
        Response nasceu = lancar(api, s, "DEBIT", "Padaria Azul", "Compra", "categoryId", ALIMENTACAO);
        exigirCategoria(nasceu, ALIMENTACAO, "USER");
        String id = lancar(api, s, "DEBIT", "Padaria Verde", "Compra").jsonPath().getString("id");
        assertThat(enviar(api, s, "PATCH", ROTA + "/" + id, Map.of("categoryId", ALIMENTACAO), "\"0\"")
                .statusCode()).isEqualTo(200);

        assertThat(regras(api, s)).hasSize(1);
        exigirCategoria(lancar(api, s, "DEBIT", "Padaria Azul", "Compra"), MERCADO, "RULE");
        exigirCategoria(lancar(api, s, "DEBIT", "Padaria Verde", "Compra"), null, "NONE");
    }

    @Test
    void deve_corrigir_sem_ensinar_quando_o_texto_e_curto_demais(ApiClient api) {
        // prova: menos de 3 caracteres não ensina e não falha · mata: 400 ou 500; regra curta; descrição como reserva
        // do estabelecimento curto
        Sessao s = entrar(api);
        for (String[] texto : new String[][] {{"ab", "Compra longa"}, {null, "xy"}}) {
            String id = lancar(api, s, "DEBIT", texto[0], texto[1]).jsonPath().getString("id");

            Response r = corrigir(api, s, id, ALIMENTACAO, "\"0\"");

            assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
            exigirCategoria(r, ALIMENTACAO, "USER");
        }
        assertThat(regras(api, s)).isEmpty();
    }

    @Test
    void deve_recusar_a_correcao_sem_mudar_a_transacao_nem_ensinar(ApiClient api) {
        // prova: o contrato de erro · mata: 404 ou 500 para a categoria; mensagem que revela que o id existe; 403 para
        // B; versão não conferida; limpar pela rota
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String id = lancar(api, a, "DEBIT", "Padaria Azul", "Compra").jsonPath().getString("id");
        String rota = ROTA + "/" + id + "/category";
        String antes = ler(api, a, ROTA + "/" + id).asString();
        String excluida = categoria(api, a);
        assertThat(enviar(api, a, "DELETE", CATEGORIAS + "/" + excluida, null, null).statusCode()).isEqualTo(204);

        java.util.Set<String> mensagens = new java.util.HashSet<>();
        for (String alvo : List.of(categoria(api, b), excluida, UUID.randomUUID().toString())) {
            Response r = corrigir(api, a, id, alvo, "\"0\"");
            ProblemaHttp.exige(r, 400, "validation", rota);
            assertThat(r.jsonPath().getList("errors.field")).containsExactly("categoryId");
            mensagens.add(r.jsonPath().getString("errors[0].message"));
        }
        assertThat(mensagens).hasSize(1);
        for (String alvo : List.of(SALARIO, TRANSFERENCIA)) {
            Response r = corrigir(api, a, id, alvo, "\"0\"");
            ProblemaHttp.exige(r, 400, "validation", rota);
            assertThat(r.jsonPath().getList("errors.field")).containsExactly("categoryId");
        }
        ApiClient cru = ApiClient.semContrato(api.porta());
        ProblemaHttp.exige(corrigir(cru, a, id, ALIMENTACAO, null), 400, "validation", rota);
        ProblemaHttp.exige(corrigir(cru, a, id, ALIMENTACAO, "0"), 400, "validation", rota);
        ProblemaHttp.exige(enviar(cru, a, "PUT", rota, Map.of(), "\"0\""), 400, "validation", rota);
        ProblemaHttp.exige(corrigir(api, a, id, ALIMENTACAO, "\"9\""), 409, "conflict", rota);
        ProblemaHttp.exige(corrigir(api, b, id, ALIMENTACAO, "\"0\""), 404, "not-found", rota);
        String nenhuma = UUID.randomUUID().toString();
        ProblemaHttp.exige(corrigir(api, a, nenhuma, ALIMENTACAO, "\"0\""), 404, "not-found",
                ROTA + "/" + nenhuma + "/category");

        assertThat(ler(api, a, ROTA + "/" + id).asString()).isEqualTo(antes);
        assertThat(regras(api, a)).isEmpty();
        assertThat(regras(api, b)).isEmpty();

        assertThat(enviar(api, a, "DELETE", ROTA + "/" + id, null, null).statusCode()).isEqualTo(204);
        ProblemaHttp.exige(corrigir(api, a, id, ALIMENTACAO, "\"0\""), 404, "not-found", rota);
        assertThat(regras(api, a)).isEmpty();
    }

    @Test
    void nao_deve_dar_a_categoria_pela_regra_de_outra_pessoa(ApiClient api) {
        // prova: o aprendizado é de cada um · mata: regra lida ou trocada sem o dono
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String deA = lancar(api, a, "DEBIT", "Padaria Azul", "Compra").jsonPath().getString("id");
        assertThat(corrigir(api, a, deA, ALIMENTACAO, "\"0\"").statusCode()).isEqualTo(200);

        Response deB = lancar(api, b, "DEBIT", "Padaria Azul", "Compra");
        exigirCategoria(deB, null, "NONE");
        assertThat(corrigir(api, b, deB.jsonPath().getString("id"), MERCADO, "\"0\"").statusCode()).isEqualTo(200);

        assertThat(regras(api, a)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("categoryId", ALIMENTACAO));
        assertThat(regras(api, b)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("categoryId", MERCADO));
    }
}
