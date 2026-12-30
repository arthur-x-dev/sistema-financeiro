package com.fintrack.categories;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.Repo;
import com.jayway.jsonpath.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.yaml.snakeyaml.Yaml;

/** M-0051, {@code /api/v1/category-rules} de ponta a ponta. Cada caso tem a sua conta. */
@E2ETest
@Tag("seguranca")
class RegrasE2E {

    private static final String ROTA = "/api/v1/category-rules";
    private static final String CATEGORIAS = "/api/v1/categories";
    private static final String MERCADO = "01940000-0000-7000-8000-000000000002";

    @Autowired
    JdbcTemplate jdbc;

    private record Conta(UUID id, String access) {
    }

    private static Conta entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Conta(UUID.fromString(c.jsonPath().getString("id")), r.jsonPath().getString("accessToken"));
    }

    private static RequestSpecification com(ApiClient api, Conta conta) {
        return api.requisicao().header("Authorization", "Bearer " + conta.access());
    }

    private static Map<String, Object> corpo(String padrao, String categoria) {
        return Map.of("matchField", "DESCRIPTION", "matchType", "CONTAINS", "pattern", padrao, "categoryId",
                categoria);
    }

    private static Response criar(ApiClient api, Conta conta, Map<String, Object> corpo) {
        return com(api, conta).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static String nova(ApiClient api, Conta conta, String padrao, String categoria) {
        Response r = criar(api, conta, corpo(padrao, categoria));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static String categoria(ApiClient api, Conta conta, String nome) {
        Response r = com(api, conta).contentType("application/json")
                .body(Cadastros.json(Map.of("name", nome, "kind", "EXPENSE"))).post(CATEGORIAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Response editar(ApiClient api, Conta conta, String id, long versao, Map<String, Object> corpo) {
        return com(api, conta).header("If-Match", "\"" + versao + "\"").contentType("application/json")
                .body(Cadastros.json(corpo)).patch(ROTA + "/" + id);
    }

    private static Response excluir(ApiClient api, Conta conta, String id) {
        return com(api, conta).delete(ROTA + "/" + id);
    }

    private static Response listar(ApiClient api, Conta conta, String consulta) {
        Response r = com(api, conta).get(ROTA + consulta);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r;
    }

    private static List<String> padroes(Response r) {
        return r.jsonPath().getList("content.pattern");
    }

    /** O padrão, a versão e se está excluída, direto do banco. */
    private String linha(String id) {
        return jdbc.queryForObject("select pattern || ':' || version || ':' || (deleted_at is not null) "
                + "from category_rules where id = cast(? as uuid)", String.class, id);
    }

    private int minhas(Conta conta) {
        return jdbc.queryForObject("select count(*) from category_rules where user_id = ?", Integer.class, conta.id());
    }

    private static List<Map<String, Object>> erros(Response r) {
        return JsonPath.read(r.asString(), "$.errors");
    }

    private static void recusado(Response r, String rota, String campo) {
        ProblemaHttp.exige(r, 400, "validation", rota);
        assertThat(ProblemaHttp.campos(r)).as(r.asString()).containsOnly(campo);
    }

    @Test
    void deve_criar_com_o_padrao_normalizado_e_listar_so_ao_dono(ApiClient api) {
        // prova: criação, resposta, gravação e dono · mata: rota ausente; padrão cru no banco ou na resposta; version 1;
        // source LEARNED; listagem sem filtro por user_id
        Conta a = entrar(api);
        Conta b = entrar(api);

        Response r = criar(api, a, corpo("  Padaria do   ZÉ ", MERCADO));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getMap("$")).containsOnlyKeys("id", "matchField", "matchType", "pattern", "categoryId",
                "priority", "source", "version").containsEntry("pattern", "padaria do ze")
                .containsEntry("categoryId", MERCADO).containsEntry("priority", 100).containsEntry("source", "USER")
                .containsEntry("version", 0);
        assertThat(linha(r.jsonPath().getString("id"))).isEqualTo("padaria do ze:0:false");
        assertThat(padroes(listar(api, a, ""))).containsExactly("padaria do ze");
        assertThat(padroes(listar(api, b, ""))).isEmpty();
    }

    @Test
    void deve_recusar_no_category_id_a_que_nao_serve_com_a_mesma_mensagem(ApiClient api) {
        // prova: alheia, excluída e inexistente são indistinguíveis, no POST e no PATCH · mata: sem filtro de dono ou de
        // excluída; 404 no id do corpo; mensagem que revela que existe
        Conta a = entrar(api);
        Conta b = entrar(api);
        String alheia = categoria(api, b, "Alheia");
        String apagada = categoria(api, a, "Apagada");
        assertThat(com(api, a).delete(CATEGORIAS + "/" + apagada).statusCode()).isEqualTo(204);
        String regra = nova(api, a, "padaria", MERCADO);

        List<Response> recusas = List.of(criar(api, a, corpo("loja um", UUID.randomUUID().toString())),
                criar(api, a, corpo("loja dois", alheia)), criar(api, a, corpo("loja tres", apagada)));
        recusas.forEach(r -> recusado(r, ROTA, "categoryId"));
        assertThat(recusas).extracting(RegrasE2E::erros).containsOnly(erros(recusas.get(0)));
        recusado(editar(api, a, regra, 0, Map.of("categoryId", alheia)), ROTA + "/" + regra, "categoryId");
        assertThat(minhas(a)).isEqualTo(1);
        assertThat(linha(regra)).isEqualTo("padaria:0:false");
    }

    @Test
    void deve_recusar_o_padrao_curto_depois_de_normalizar_sem_gravar(ApiClient api) {
        // prova: mínimo de 3 · mata: contar antes de normalizar; vazio gravado
        Conta a = entrar(api);

        for (String curto : List.of("  ÁB  ", "a      ", "\u0301\u0301\u0301a")) {
            recusado(criar(ApiClient.semContrato(api.porta()), a, corpo(curto, MERCADO)), ROTA, "pattern");
        }
        assertThat(minhas(a)).isZero();
    }

    @Test
    void deve_recusar_com_409_a_condicao_repetida_e_libera_la_ao_excluir(ApiClient api) {
        // prova: uma regra viva por campo, tipo e padrão normalizado (G1) · mata: comparar o texto cru; chave sem o
        // tipo ou o campo; unicidade global; índice sem «where deleted_at is null»
        Conta a = entrar(api);
        String id = nova(api, a, "padaria", MERCADO);

        ProblemaHttp.exige(criar(api, a, corpo(" PADARIÁ ", "01940000-0000-7000-8000-000000000001")), 409, "conflict",
                ROTA);
        assertThat(criar(api, a, Map.of("matchField", "MERCHANT", "matchType", "CONTAINS", "pattern", "padaria",
                "categoryId", MERCADO)).statusCode()).isEqualTo(201);
        assertThat(criar(api, a, Map.of("matchField", "DESCRIPTION", "matchType", "EQUALS", "pattern", "padaria",
                "categoryId", MERCADO)).statusCode()).isEqualTo(201);
        nova(api, entrar(api), "padaria", MERCADO);
        String outra = nova(api, a, "mercearia", MERCADO);
        ProblemaHttp.exige(editar(api, a, outra, 0, Map.of("pattern", "Padaria")), 409, "conflict",
                ROTA + "/" + outra);
        assertThat(linha(outra)).isEqualTo("mercearia:0:false");

        assertThat(excluir(api, a, id).statusCode()).isEqualTo(204);
        nova(api, a, "padaria", MERCADO);
    }

    @Test
    void deve_editar_com_a_versao_certa_e_tornar_a_aprendida_da_pessoa(ApiClient api) {
        // prova: If-Match, ETag, campos mantidos e G2 · mata: sem subir version; sem where version; source LEARNED
        // depois de editada; campo ausente apagado
        Conta a = entrar(api);
        String id = nova(api, a, "padaria", MERCADO);
        jdbc.update("update category_rules set source = 'LEARNED' where id = cast(? as uuid)", id);

        Response r = editar(api, a, id, 0, Map.of("priority", 5));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        assertThat(r.jsonPath().getMap("$")).containsEntry("pattern", "padaria").containsEntry("priority", 5)
                .containsEntry("categoryId", MERCADO).containsEntry("matchType", "CONTAINS")
                .containsEntry("source", "USER").containsEntry("version", 1);
        ProblemaHttp.exige(editar(api, a, id, 0, Map.of("priority", 6)), 409, "conflict", ROTA + "/" + id);
        assertThat(listar(api, a, "").jsonPath().getString("content[0].source")).isEqualTo("USER");
    }

    @Test
    void deve_dar_404_na_regra_alheia_sem_mudar_nada(ApiClient api) {
        // prova: B não altera nem exclui a de A · mata: PATCH ou DELETE sem filtro de dono; 409 (versão) antes do 404
        Conta a = entrar(api);
        Conta b = entrar(api);
        String id = nova(api, a, "padaria", MERCADO);

        ProblemaHttp.exige(editar(api, b, id, 0, Map.of("priority", 1)), 404, "not-found", ROTA + "/" + id);
        ProblemaHttp.exige(editar(api, b, id, 9, Map.of("priority", 1)), 404, "not-found", ROTA + "/" + id);
        ProblemaHttp.exige(excluir(api, b, id), 404, "not-found", ROTA + "/" + id);
        assertThat(linha(id)).isEqualTo("padaria:0:false");

        assertThat(excluir(api, a, id).statusCode()).isEqualTo(204);
        assertThat(linha(id)).startsWith("padaria:").endsWith(":true");
        ProblemaHttp.exige(excluir(api, a, id), 404, "not-found", ROTA + "/" + id);
        ProblemaHttp.exige(editar(api, a, id, 0, Map.of("priority", 1)), 404, "not-found", ROTA + "/" + id);
        assertThat(padroes(listar(api, a, ""))).isEmpty();
    }

    @Test
    void deve_levar_so_as_regras_da_categoria_excluida(ApiClient api) {
        // prova: a categoria leva as regras · mata: regra órfã viva; apagar todas as da pessoa; delete físico
        Conta a = entrar(api);
        String some = categoria(api, a, "Some");
        String fica = categoria(api, a, "Fica");
        String um = nova(api, a, "loja um", some);
        String dois = nova(api, a, "loja dois", some);
        String tres = nova(api, a, "loja tres", fica);

        assertThat(com(api, a).delete(CATEGORIAS + "/" + some).statusCode()).isEqualTo(204);

        assertThat(padroes(listar(api, a, ""))).containsExactly("loja tres");
        assertThat(linha(um)).endsWith(":true");
        assertThat(linha(dois)).endsWith(":true");
        assertThat(linha(tres)).endsWith(":false");
        ProblemaHttp.exige(excluir(api, a, um), 404, "not-found", ROTA + "/" + um);
    }

    @Test
    void deve_paginar_por_prioridade_com_desempate_por_id_e_ordenar_por_padrao(ApiClient api) {
        // prova: ordem, direção, página e total · mata: sort ignorado; empate sem ordem por id; total da página
        Conta a = entrar(api);
        String c = nova(api, a, "ccc", MERCADO);
        String b = nova(api, a, "bbb", MERCADO);
        String z = nova(api, a, "aaa", MERCADO);
        assertThat(editar(api, a, z, 0, Map.of("priority", 200)).statusCode()).isEqualTo(200);
        // a regra mais velha é a última a ser gravada: sem desempate, a ordem física a poria no fim
        assertThat(editar(api, a, c, 0, Map.of("matchType", "EQUALS")).statusCode()).isEqualTo(200);

        assertThat(listar(api, a, "").jsonPath().getList("content.id", String.class)).containsExactly(c, b, z);
        assertThat(listar(api, a, "?sort=priority,desc").jsonPath().getList("content.id", String.class))
                .containsExactly(z, c, b);
        assertThat(padroes(listar(api, a, "?sort=pattern"))).containsExactly("aaa", "bbb", "ccc");
        Response segunda = listar(api, a, "?size=2&page=1");
        assertThat(padroes(segunda)).containsExactly("aaa");
        assertThat(segunda.jsonPath().getInt("page.totalElements")).isEqualTo(3);
    }

    @Test
    void deve_contar_so_as_regras_vivas_do_dono(ApiClient api) {
        // prova: o total da página · mata: count sem filtro de user_id ou de deleted_at
        Conta a = entrar(api);
        nova(api, entrar(api), "padaria", MERCADO);
        assertThat(excluir(api, a, nova(api, a, "padaria", MERCADO)).statusCode()).isEqualTo(204);
        nova(api, a, "mercearia", MERCADO);

        assertThat(listar(api, a, "").jsonPath().getInt("page.totalElements")).isEqualTo(1);
    }

    @Test
    void deve_ordenar_por_padrao_ao_contrario_com_desempate_crescente_por_id(ApiClient api) {
        // prova: pattern nas duas direções, com empate · mata: pattern,desc crescente; empate sem id ou com id
        // decrescente. O mesmo padrão cabe em campos diferentes
        Conta a = entrar(api);
        String primeira = nova(api, a, "mmm", MERCADO);
        Response r = criar(api, a, Map.of("matchField", "MERCHANT", "matchType", "CONTAINS", "pattern", "mmm",
                "categoryId", MERCADO));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String segunda = r.jsonPath().getString("id");
        String aaa = nova(api, a, "aaa", MERCADO);
        String zzz = nova(api, a, "zzz", MERCADO);
        // a mais velha do empate é a última gravada: sem desempate, a ordem física a poria no fim
        assertThat(editar(api, a, primeira, 0, Map.of("priority", 100)).statusCode()).isEqualTo(200);

        assertThat(listar(api, a, "?sort=pattern,desc").jsonPath().getList("content.id", String.class))
                .containsExactly(zzz, primeira, segunda, aaa);
        assertThat(listar(api, a, "?sort=pattern,asc").jsonPath().getList("content.id", String.class))
                .containsExactly(aaa, primeira, segunda, zzz);
    }

    @Test
    void deve_deixar_como_esta_a_regra_ja_excluida_quando_a_categoria_sai(ApiClient api) {
        // prova: só as vivas mudam · mata: exclusão da categoria sem «deleted_at is null», que regrava a data
        Conta a = entrar(api);
        String categoria = categoria(api, a, "Some depois");
        String id = nova(api, a, "loja velha", categoria);
        assertThat(excluir(api, a, id).statusCode()).isEqualTo(204);
        String consulta = "select deleted_at::text || ':' || version from category_rules where id = cast(? as uuid)";
        String antes = jdbc.queryForObject(consulta, String.class, id);

        assertThat(com(api, a).delete(CATEGORIAS + "/" + categoria).statusCode()).isEqualTo(204);

        assertThat(jdbc.queryForObject(consulta, String.class, id)).isEqualTo(antes);
    }

    @Test
    void deve_registrar_criar_editar_e_excluir_na_trilha_sem_o_texto(ApiClient api) {
        // prova: regra 9 · mata: trilha ausente numa das três; padrão no details; recusa registrada
        Conta a = entrar(api);
        String id = nova(api, a, "test-padrao-da-trilha", MERCADO);
        assertThat(editar(api, a, id, 0, Map.of("pattern", "test-outro-da-trilha")).statusCode()).isEqualTo(200);
        assertThat(editar(api, a, id, 0, Map.of("priority", 1)).statusCode()).isEqualTo(409);
        assertThat(excluir(api, a, id).statusCode()).isEqualTo(204);

        List<Map<String, Object>> trilha = jdbc.queryForList("select action, entity_type, entity_id::text as entidade, "
                + "details::text as details from audit_log where actor_user_id = ? and action like 'CATEGORY_RULE%' "
                + "order by id", a.id());

        assertThat(trilha).extracting(l -> l.get("action")).containsExactly("CATEGORY_RULE_CREATED",
                "CATEGORY_RULE_UPDATED", "CATEGORY_RULE_DELETED");
        assertThat(trilha).allSatisfy(l -> {
            assertThat(l).containsEntry("entity_type", "category_rule").containsEntry("entidade", id);
            assertThat(String.valueOf(l.get("details"))).doesNotContain("test-");
        });
    }

    @Test
    void deve_aceitar_os_exemplos_de_pedido_que_o_contrato_publica(ApiClient api) {
        // prova: todo exemplo é aceito pela própria rota · mata: categoryId de mentira; padrão curto
        Conta a = entrar(api);

        Response criada = criar(api, a, exemplo(ROTA, "post"));
        assertThat(criada.statusCode()).as(criada.asString()).isEqualTo(201);
        Response editada = com(api, a).header("If-Match", "\"0\"").contentType("application/json")
                .body(Cadastros.json(exemplo(ROTA + "/{id}", "patch")))
                .patch(ROTA + "/" + criada.jsonPath().getString("id"));
        assertThat(editada.statusCode()).as(editada.asString()).isEqualTo(200);
    }

    private static Map<String, Object> exemplo(String caminho, String metodo) {
        Object doc = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        Object exemplos = em(doc, "paths", caminho, metodo, "requestBody", "content", "application/json", "examples");
        assertThat(exemplos).as("exemplo de %s %s no api.yml", metodo, caminho).isNotNull();
        return mapa(em(mapa(exemplos).values().iterator().next(), "value"));
    }

    private static Object em(Object no, String... chaves) {
        Object atual = no;
        for (String chave : chaves) {
            atual = atual == null ? null : mapa(atual).get(chave);
        }
        return atual;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        return (Map<String, Object>) o;
    }
}
