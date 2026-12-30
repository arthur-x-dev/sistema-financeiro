package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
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

/** M-0053: marcar, filtrar por tag e listar as tags em uso, de ponta a ponta. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class TagsE2E {

    private static final String ROTA = "/api/v1/transactions";
    private static final String TAGS = "/api/v1/tags";
    private static final String CONTAS = "/api/v1/accounts";
    /** «Mercado», do sistema. */
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";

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
        Response conta = api.requisicao().header("Authorization", "Bearer " + access).contentType("application/json")
                .body(Cadastros.json(Map.of("type", "CHECKING", "name", "Teste",
                        "openingBalance", Map.of("amount", "100.00", "currency", "BRL")))).post(CONTAS);
        assertThat(conta.statusCode()).as(conta.asString()).isEqualTo(201);
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), access, conta.jsonPath().getString("id"));
    }

    private static RequestSpecification pedido(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    private static Map<String, Object> lancamento(Sessao s, List<String> tags) {
        Map<String, Object> corpo = new LinkedHashMap<>(Map.of("accountId", s.conta(),
                "amount", Map.of("amount", "1.00", "currency", "BRL"), "direction", "DEBIT",
                "bookedAt", "2026-01-10T12:00:00Z", "description", "Teste"));
        if (tags != null) {
            corpo.put("tags", tags);
        }
        return corpo;
    }

    private static Response criar(ApiClient api, Sessao s, Map<String, Object> corpo) {
        return pedido(api, s).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static String lancado(ApiClient api, Sessao s, String... tags) {
        Response r = criar(api, s, lancamento(s, List.of(tags)));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Response ler(ApiClient api, Sessao s, String id) {
        return pedido(api, s).get(ROTA + "/" + id);
    }

    private static List<String> tagsDe(Response r) {
        assertThat(r.statusCode()).as(r.asString()).isIn(200, 201);
        return r.jsonPath().getList("tags");
    }

    private static Response editar(ApiClient api, Sessao s, String id, String etag, Map<String, Object> corpo) {
        return pedido(api, s).header("If-Match", etag).contentType("application/json").body(Cadastros.json(corpo))
                .patch(ROTA + "/" + id);
    }

    private static Map<String, Object> comTags(Object tags) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("tags", tags);
        return corpo;
    }

    private static List<String> emUso(ApiClient api, Sessao s) {
        Response r = pedido(api, s).queryParam("size", "100").get(TAGS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getInt("page.totalElements")).isEqualTo(r.jsonPath().getList("content").size());
        return r.jsonPath().getList("content.name");
    }

    private static List<String> achadas(ApiClient api, Sessao s, String... filtros) {
        RequestSpecification pedido = pedido(api, s);
        for (int i = 0; i < filtros.length; i += 2) {
            pedido = pedido.queryParam(filtros[i], filtros[i + 1]);
        }
        Response r = pedido.get(ROTA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        List<String> ids = r.jsonPath().getList("content.id");
        assertThat(r.jsonPath().getInt("page.totalElements")).as("total de %s", (Object) filtros).isEqualTo(ids.size());
        return ids;
    }

    private int linhasDeTag(Sessao s) {
        return jdbc.queryForObject("select count(*) from tags where user_id = ?", Integer.class, s.usuario());
    }

    private String saldo(Sessao s) {
        return jdbc.queryForObject("select balance::text from accounts where id = cast(? as uuid)", String.class,
                s.conta());
    }

    @Test
    void deve_juntar_as_iguais_sem_olhar_a_caixa_e_a_forma_unicode_e_mostrar_a_primeira_grafia(ApiClient api) {
        // prova: aparo, NFC, iguais no mesmo pedido e entre pedidos, ordem sem caixa, [] sem tag · mata: sem strip;
        // sem NFC (duas linhas para o mesmo «café»); comparação com caixa; grafia trocada pelo último uso; ordem de
        // envio; TextNormalizer (funde «maca» com «maçã»); tags omitidas quando vazias
        Sessao s = entrar(api);

        Response r = criar(api, s, lancamento(s, List.of("gama", "  Beta ", "alfa", "BETA", "Café", "Cafe\u0301",
                "maçã", "maca")));

        assertThat(tagsDe(r)).containsExactlyInAnyOrder("gama", "Beta", "alfa", "Café", "maçã", "maca");
        assertThat(tagsDe(r)).containsSubsequence("alfa", "Beta", "Café", "gama");
        String id = r.jsonPath().getString("id");
        assertThat(tagsDe(ler(api, s, id))).isEqualTo(tagsDe(r));
        assertThat(linhasDeTag(s)).isEqualTo(6);
        assertThat(tagsDe(criar(api, s, lancamento(s, List.of("ALFA", "CAFÉ"))))).containsExactly("alfa", "Café");
        assertThat(linhasDeTag(s)).isEqualTo(6);
        assertThat(tagsDe(criar(api, s, lancamento(s, null)))).isEmpty();
        Response lista = pedido(api, s).get(ROTA);
        assertThat(lista.jsonPath().getList("content.find { it.id == '" + id + "' }.tags", String.class))
                .isEqualTo(tagsDe(r));
    }

    @Test
    void deve_substituir_a_lista_inteira_no_patch_subindo_a_versao_sem_mexer_no_saldo(ApiClient api,
            CapturedOutput log) {
        // prova: ausente fica, [] e null limpam, a lista substitui, ETag sobe, saldo parado, trilha só com o nome do
        // campo · mata: PATCH que acrescenta; ausente limpando; versão parada; saldo movido; texto na trilha ou no log
        Sessao s = entrar(api);
        String id = lancado(api, s, "Segredo-Um", "segredo-dois");
        String saldo = saldo(s);

        Response trocou = editar(api, s, id, "\"0\"", comTags(List.of("segredo-dois", "segredo-tres")));

        assertThat(tagsDe(trocou)).containsExactly("segredo-dois", "segredo-tres");
        assertThat(trocou.header("ETag")).isEqualTo("\"1\"");
        assertThat(trocou.jsonPath().getInt("version")).isEqualTo(1);
        assertThat(tagsDe(ler(api, s, id))).containsExactly("segredo-dois", "segredo-tres");

        assertThat(tagsDe(editar(api, s, id, "\"1\"", Map.of("notes", "Teste"))))
                .containsExactly("segredo-dois", "segredo-tres");
        ProblemaHttp.exige(editar(api, s, id, "\"1\"", comTags(List.of("segredo-velho"))), 409, "conflict",
                ROTA + "/" + id);
        assertThat(tagsDe(ler(api, s, id))).containsExactly("segredo-dois", "segredo-tres");
        assertThat(linhasDeTag(s)).as("a edição recusada não cria tag").isEqualTo(3);
        Response vazia = editar(api, s, id, "\"2\"", comTags(List.of()));
        assertThat(tagsDe(vazia)).isEmpty();
        assertThat(vazia.header("ETag")).isEqualTo("\"3\"");
        assertThat(tagsDe(editar(api, s, id, "\"3\"", comTags(List.of("segredo-um"))))).containsExactly("Segredo-Um");
        assertThat(tagsDe(editar(api, s, id, "\"4\"", comTags(null)))).isEmpty();
        assertThat(saldo(s)).isEqualTo(saldo);
        assertThat(jdbc.queryForList("select details::text from audit_log where entity_id = cast(? as uuid) "
                + "and action = 'TRANSACTION_UPDATED' order by id", String.class, id))
                .hasSize(5).first().asString().contains("\"tags\"").doesNotContainIgnoringCase("segredo");
        assertThat(jdbc.queryForList("select details::text from audit_log where actor_user_id = ?", String.class,
                s.usuario())).noneSatisfy(d -> assertThat(d).containsIgnoringCase("segredo-"));
        assertThat(log.getAll()).doesNotContainIgnoringCase("segredo-um", "segredo-dois", "segredo-tres");
    }

    @Test
    void deve_manter_as_tags_quando_a_categoria_e_corrigida(ApiClient api) {
        // prova: a correção devolve e guarda as tags · mata: a resposta do PUT sem as tags; correção que as apaga
        Sessao s = entrar(api);
        String id = lancado(api, s, "viagem");

        Response r = pedido(api, s).header("If-Match", "\"0\"").contentType("application/json")
                .body(Cadastros.json(Map.of("categoryId", MERCADO))).put(ROTA + "/" + id + "/category");

        assertThat(tagsDe(r)).containsExactly("viagem");
        assertThat(tagsDe(ler(api, s, id))).containsExactly("viagem");
    }

    @Test
    void deve_recusar_no_campo_tags_sem_gravar_nada_e_sem_500(ApiClient api) {
        // prova: os limites chegam como 400, não como erro do banco · mata: U+0000 virando 500; lançamento gravado
        // antes da validação; tag criada por pedido recusado
        Sessao s = entrar(api);
        ApiClient sem = ApiClient.semContrato(api.porta());
        for (Object tags : List.of(List.of("boa", "a\u0000b"), List.of("boa", "a".repeat(41)), List.of("boa", " "),
                java.util.Collections.nCopies(11, "boa"))) {
            Map<String, Object> corpo = lancamento(s, null);
            corpo.put("tags", tags);
            ProblemaHttp.exige(criar(sem, s, corpo), 400, "validation", ROTA);
        }

        assertThat(linhasDeTag(s)).isZero();
        assertThat(achadas(api, s)).isEmpty();
        assertThat(saldo(s)).isEqualTo("100.0000");
    }

    @Test
    void deve_filtrar_pela_tag_exata_sem_olhar_a_caixa_so_entre_as_proprias(ApiClient api) {
        // prova: um filtro, somado aos outros, na página e na contagem · mata: like (% e _ como curinga); trecho no
        // lugar da tag inteira; caixa contando; filtro fora da contagem; excluída ou de outra pessoa; tag desconhecida
        // como «sem filtro»; join que repete a transação
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String viagem = lancado(api, a, "Viagem", "outra");
        String porcento = lancado(api, a, "100%");
        String sublinhado = lancado(api, a, "a_b");
        String comum = lancado(api, a, "axb", "1000", "viagens");
        String cafe = lancado(api, a, "café");
        String apagada = lancado(api, a, "viagem");
        assertThat(pedido(api, a).delete(ROTA + "/" + apagada).statusCode()).isEqualTo(204);
        lancado(api, b, "viagem", "alheia");

        assertThat(achadas(api, a, "tag", "viagem")).containsExactly(viagem);
        assertThat(achadas(api, a, "tag", " VIAGEM ")).containsExactly(viagem);
        assertThat(achadas(api, a, "tag", "100%")).containsExactly(porcento);
        assertThat(achadas(api, a, "tag", "a_b")).containsExactly(sublinhado);
        assertThat(achadas(api, a, "tag", "CAFE\u0301")).containsExactly(cafe);
        assertThat(achadas(api, a, "tag", "viag")).isEmpty();
        assertThat(achadas(api, a, "tag", "%")).isEmpty();
        assertThat(achadas(api, a, "tag", "alheia")).isEmpty();
        assertThat(achadas(api, a, "tag", "nao-existe")).isEmpty();
        assertThat(achadas(api, a, "tag", "viagem", "direction", "CREDIT")).isEmpty();
        assertThat(achadas(api, a, "tag", "outra", "direction", "DEBIT")).containsExactly(viagem);
        // o validador do cliente dá o parâmetro vazio ou em branco como ausente e nem manda o pedido, embora ele seja
        // opcional no contrato
        ApiClient sem = ApiClient.semContrato(api.porta());
        for (String vazio : List.of("", "   ")) {
            assertThat(achadas(sem, a, "tag", vazio))
                    .containsExactlyInAnyOrder(viagem, porcento, sublinhado, comum, cafe);
        }
        for (String ruim : List.of("a\u0000", "\u0000", "a".repeat(41))) {
            Response r = pedido(sem, a).queryParam("tag", ruim).get(ROTA);
            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(r.jsonPath().getList("errors.field")).containsExactly("tag");
        }
    }

    @Test
    void deve_listar_so_as_tags_em_uso_por_transacao_viva_da_pessoa(ApiClient api) {
        // prova: isolamento, ordem sem caixa, páginas e o destino da tag sem uso · mata: listar a tabela tags; contar
        // o vínculo de transação excluída; repetir a tag de duas transações; sem user_id; sem paginar
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        assertThat(emUso(api, a)).isEmpty();
        String primeira = lancado(api, a, "gama", "Beta");
        String segunda = lancado(api, a, "beta", "alfa");
        lancado(api, b, "delta", "BETA");

        assertThat(emUso(api, a)).containsExactly("alfa", "Beta", "gama");
        assertThat(emUso(api, b)).containsExactly("BETA", "delta");
        Response pagina = pedido(api, a).queryParam("size", "2").queryParam("page", "1").get(TAGS);
        assertThat(pagina.jsonPath().getList("content.name")).containsExactly("gama");
        assertThat(pagina.jsonPath().getInt("page.totalElements")).isEqualTo(3);
        Response alem = pedido(api, a).queryParam("page", "9").get(TAGS);
        assertThat(alem.jsonPath().getList("content")).isEmpty();
        assertThat(alem.jsonPath().getInt("page.totalElements")).isEqualTo(3);
        assertThat(pedido(api, a).queryParam("sort", "name,desc").get(TAGS).jsonPath().getList("content.name"))
                .containsExactly("gama", "Beta", "alfa");

        assertThat(pedido(api, a).delete(ROTA + "/" + segunda).statusCode()).isEqualTo(204);
        assertThat(emUso(api, a)).containsExactly("Beta", "gama");
        assertThat(editar(api, a, primeira, "\"0\"", comTags(List.of())).statusCode()).isEqualTo(200);
        assertThat(emUso(api, a)).isEmpty();
        // a tag sem uso continua gravada, com a grafia do primeiro uso
        assertThat(linhasDeTag(a)).isEqualTo(3);
        assertThat(tagsDe(criar(api, a, lancamento(a, List.of("ALFA"))))).containsExactly("alfa");
        assertThat(linhasDeTag(a)).isEqualTo(3);
    }

    @Test
    void deve_ordenar_sem_caixa_tambem_quando_a_tag_ja_existia(ApiClient api) {
        // prova: a ordem é do SQL, não a de gravação dos vínculos · mata: subconsulta sem order by; ordem pelo texto
        // com caixa, na leitura ou na resposta da escrita
        Sessao s = entrar(api);
        lancado(api, s, "Zeta");
        lancado(api, s, "beta");

        Response r = criar(api, s, lancamento(s, List.of("zeta", "beta")));

        assertThat(tagsDe(r)).containsExactly("beta", "Zeta");
        String id = r.jsonPath().getString("id");
        // os vínculos regravados fora da ordem: sem order by, o banco devolve a do índice ou a da gravação
        assertThat(jdbc.update("delete from transaction_tags where transaction_id = cast(? as uuid)", id)).isEqualTo(2);
        for (String nome : List.of("Zeta", "beta")) {
            assertThat(jdbc.update("insert into transaction_tags (transaction_id, tag_id, user_id) "
                    + "select cast(? as uuid), id, user_id from tags where user_id = ? and name = ?", id, s.usuario(),
                    nome)).isEqualTo(1);
        }
        assertThat(tagsDe(ler(api, s, id))).containsExactly("beta", "Zeta");
    }

    @Test
    void deve_ignorar_o_vinculo_que_nao_e_do_dono_da_transacao_e_da_tag(ApiClient api) {
        // prova: cada leitura confere o dono no vínculo e na tag (D2), e a gravação só vincula tag própria · mata: tag
        // marcada sem user_id (liga a de outra pessoa de mesmo nome); subconsulta, filtro ou lista sem o user_id
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String deA = lancado(api, a, "Viagem");

        Response r = criar(api, b, lancamento(b, List.of("viagem")));

        assertThat(tagsDe(r)).containsExactly("viagem");
        String deB = r.jsonPath().getString("id");
        assertThat(jdbc.queryForObject("select count(*) from transaction_tags where transaction_id = cast(? as uuid)",
                Integer.class, deB)).isEqualTo(1);

        // vínculos que a aplicação não grava: um com o user_id de quem é a tag, outro com o de quem é a transação
        lancado(api, b, "so-vinculo-alheio", "so-tag-alheia");
        String antes = lancado(api, a, "marca-de-outro");
        assertThat(editar(api, a, antes, "\"0\"", comTags(List.of())).statusCode()).isEqualTo(200);
        String liga = "insert into transaction_tags (transaction_id, tag_id, user_id) select cast(? as uuid), id, ? "
                + "from tags where user_id = ? and name = ?";
        try {
            assertThat(jdbc.update(liga, deA, b.usuario(), b.usuario(), "so-vinculo-alheio")).isEqualTo(1);
            assertThat(jdbc.update(liga, deA, a.usuario(), b.usuario(), "so-tag-alheia")).isEqualTo(1);
            // a tag e a transação são de A, e só o vínculo é de outra pessoa
            assertThat(jdbc.update(liga, deA, b.usuario(), a.usuario(), "marca-de-outro")).isEqualTo(1);

            assertThat(tagsDe(ler(api, a, deA))).containsExactly("Viagem");
            assertThat(achadas(api, a, "tag", "so-vinculo-alheio")).isEmpty();
            assertThat(achadas(api, a, "tag", "so-tag-alheia")).isEmpty();
            assertThat(achadas(api, a, "tag", "marca-de-outro")).isEmpty();
            assertThat(emUso(api, a)).containsExactly("Viagem");
        } finally {
            jdbc.update("delete from transaction_tags where transaction_id = cast(? as uuid) and (user_id = ? or "
                    + "tag_id in (select id from tags where user_id = ?))", deA, b.usuario(), b.usuario());
        }
    }

    @Test
    void deve_nao_contar_em_uso_a_tag_ligada_so_a_transacao_de_outra_pessoa(ApiClient api) {
        // prova: a lista confere o dono da transação · mata: tag própria dada como em uso pelo vínculo com a
        // transação alheia
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String deB = lancado(api, b);
        String deA = lancado(api, a, "so-de-a");
        assertThat(editar(api, a, deA, "\"0\"", comTags(List.of())).statusCode()).isEqualTo(200);
        try {
            assertThat(jdbc.update("insert into transaction_tags (transaction_id, tag_id, user_id) "
                    + "select cast(? as uuid), id, user_id from tags where user_id = ?", deB, a.usuario())).isEqualTo(1);

            assertThat(emUso(api, a)).isEmpty();
        } finally {
            jdbc.update("delete from transaction_tags where transaction_id = cast(? as uuid)", deB);
        }
    }

    @Test
    void deve_aceitar_dez_tags_de_quarenta_pontos_de_codigo(ApiClient api) {
        // prova: o teto contado em code points chega ao banco · mata: coluna ou regra contando unidades UTF-16
        Sessao s = entrar(api);
        List<String> dez = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            dez.add("😀".repeat(39) + i);
        }

        assertThat(tagsDe(criar(api, s, lancamento(s, dez)))).hasSize(10).containsExactlyElementsOf(dez);
    }
}
