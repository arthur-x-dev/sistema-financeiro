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

/**
 * M-0048, {@code /api/v1/categories} de ponta a ponta. O banco é o da suíte: cada caso tem a sua conta, e as do sistema
 * só vêm da migration, por isso uma conta nova vê exatamente as da D11.
 */
@E2ETest
@Tag("seguranca")
class CategoriasE2E {

    private static final String ROTA = "/api/v1/categories";

    /** A lista da D11 na ordem padrão, {@code name,asc} sem olhar a caixa. */
    private static final List<String> DO_SISTEMA = List.of("Alimentação:EXPENSE", "Assinaturas:EXPENSE",
            "Compras:EXPENSE", "Educação:EXPENSE", "Impostos e taxas:EXPENSE", "Lazer:EXPENSE", "Mercado:EXPENSE",
            "Moradia:EXPENSE", "Outras receitas:INCOME", "Outros gastos:EXPENSE", "Reembolsos:INCOME",
            "Rendimentos:INCOME", "Salário:INCOME", "Saúde:EXPENSE", "Transferência:TRANSFER", "Transporte:EXPENSE",
            "Viagem:EXPENSE");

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

    private static Response criar(ApiClient api, Conta conta, Map<String, Object> corpo) {
        return com(api, conta).contentType("application/json").body(Cadastros.json(corpo)).post(ROTA);
    }

    private static Response criar(ApiClient api, Conta conta, String nome, String kind) {
        return criar(api, conta, Map.of("name", nome, "kind", kind));
    }

    private static String nova(ApiClient api, Conta conta, String nome, String kind) {
        Response r = criar(api, conta, nome, kind);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static String filha(ApiClient api, Conta conta, String nome, String kind, String pai) {
        Response r = criar(api, conta, Map.of("name", nome, "kind", kind, "parentId", pai));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static Response renomear(ApiClient api, Conta conta, String id, long versao, String nome) {
        return com(api, conta).header("If-Match", "\"" + versao + "\"").contentType("application/json")
                .body(Cadastros.json(Map.of("name", nome))).patch(ROTA + "/" + id);
    }

    private static Response excluir(ApiClient api, Conta conta, String id) {
        return com(api, conta).delete(ROTA + "/" + id);
    }

    private static Response listar(ApiClient api, Conta conta, String consulta) {
        Response r = com(api, conta).get(ROTA + consulta);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r;
    }

    private static List<String> nomes(Response r) {
        return r.jsonPath().getList("content.name");
    }

    private static String idDoSistema(ApiClient api, Conta conta, String nome) {
        String id = listar(api, conta, "?size=100").jsonPath()
                .getString("content.find { it.system && it.name == '" + nome + "' }.id");
        assertThat(id).as(nome).isNotBlank();
        return id;
    }

    /** O nome, a versão e se está excluída, direto do banco. */
    private String linha(String id) {
        return jdbc.queryForObject("select name || ':' || version || ':' || (deleted_at is not null) "
                + "from categories where id = cast(? as uuid)", String.class, id);
    }

    private int minhas(Conta conta) {
        return jdbc.queryForObject("select count(*) from categories where user_id = ?", Integer.class, conta.id());
    }

    private static List<Map<String, Object>> erros(Response r) {
        return JsonPath.read(r.asString(), "$.errors");
    }

    private static void recusado(Response r, String rota, String campo) {
        ProblemaHttp.exige(r, 400, "validation", rota);
        assertThat(ProblemaHttp.campos(r)).as(r.asString()).containsOnly(campo);
    }

    @Test
    void deve_listar_a_conta_nova_as_categorias_da_d11_em_ordem_de_nome(ApiClient api) {
        // prova: a lista inicial e o formato Pagina · mata: rota ausente; nome sem acento, a mais ou a menos; kind
        // trocado; sistema com system=false; parentId nulo serializado; padrão fora de name,asc
        Response r = listar(api, entrar(api), "");

        List<Map<String, Object>> itens = r.jsonPath().getList("content");
        assertThat(itens.stream().map(i -> i.get("name") + ":" + i.get("kind")).toList())
                .containsExactlyElementsOf(DO_SISTEMA);
        assertThat(itens).allSatisfy(i -> {
            assertThat(i).containsOnlyKeys("id", "name", "kind", "system", "version");
            assertThat(i.get("system")).isEqualTo(true);
            assertThat(i.get("version")).isEqualTo(0);
        });
        assertThat(r.jsonPath().getInt("page.totalElements")).isEqualTo(17);
        assertThat(r.jsonPath().getInt("page.size")).isEqualTo(20);
    }

    @Test
    void deve_criar_raiz_e_filha_que_so_o_dono_ve(ApiClient api) {
        // prova: criação, resposta e dono · mata: listagem sem filtro por user_id; version inicial 1; parentId perdido;
        // nome sem strip
        Conta a = entrar(api);
        Conta b = entrar(api);

        Response raiz = criar(api, a, "  Pets  ", "EXPENSE");
        assertThat(raiz.statusCode()).as(raiz.asString()).isEqualTo(201);
        assertThat(raiz.jsonPath().getMap("$")).containsOnlyKeys("id", "name", "kind", "system", "version")
                .containsEntry("name", "Pets").containsEntry("kind", "EXPENSE").containsEntry("system", false)
                .containsEntry("version", 0);
        String pai = raiz.jsonPath().getString("id");
        Response filha = criar(api, a, Map.of("name", "Ração", "kind", "EXPENSE", "parentId", pai));
        assertThat(filha.statusCode()).as(filha.asString()).isEqualTo(201);
        assertThat(filha.jsonPath().getString("parentId")).isEqualTo(pai);

        assertThat(nomes(listar(api, a, "?size=100"))).contains("Pets", "Ração").hasSize(19);
        assertThat(listar(api, a, "?size=100").jsonPath().getString("content.find { it.name == 'Ração' }.parentId"))
                .isEqualTo(pai);
        assertThat(nomes(listar(api, b, "?size=100"))).doesNotContain("Pets", "Ração").hasSize(17);
    }

    @Test
    void deve_aceitar_a_filha_de_uma_categoria_do_sistema_do_mesmo_tipo(ApiClient api) {
        // prova: G1 · mata: pai restrito às categorias da pessoa
        Conta a = entrar(api);

        String mercado = idDoSistema(api, a, "Mercado");
        filha(api, a, "Padaria", "EXPENSE", mercado);

        assertThat(nomes(listar(api, a, "?size=100"))).contains("Padaria");
        // entre as filhas de uma do sistema, o nome é único por pessoa
        ProblemaHttp.exige(criar(api, a, Map.of("name", "PADARIA", "kind", "EXPENSE", "parentId", mercado)), 409,
                "conflict", ROTA);
        Conta b = entrar(api);
        filha(api, b, "Padaria", "EXPENSE", mercado);
    }

    @Test
    void deve_filtrar_por_tipo_paginar_e_ordenar_com_desempate_por_id(ApiClient api) {
        // prova: filtro, página, direção e desempate · mata: kind ignorado (na lista ou no total); size ignorado;
        // sort ignorado; empate sem ordem por id; ordem sensível à caixa
        Conta a = entrar(api);
        String p1 = nova(api, a, "zz um", "INCOME");
        String p2 = nova(api, a, "ZZ dois", "INCOME");
        List<String> gemeas = List.of(filha(api, a, "zzz gêmea", "INCOME", p1),
                filha(api, a, "zzz gêmea", "INCOME", p2)).stream().sorted().toList();

        Response receitas = listar(api, a, "?kind=INCOME&size=100");
        assertThat(receitas.jsonPath().getList("content.kind", String.class)).containsOnly("INCOME");
        assertThat(receitas.jsonPath().getInt("page.totalElements")).isEqualTo(8);
        assertThat(nomes(receitas)).containsSubsequence("Salário", "ZZ dois", "zz um", "zzz gêmea", "zzz gêmea");
        assertThat(receitas.jsonPath().getList("content.findAll { it.name == 'zzz gêmea' }.id", String.class))
                .containsExactlyElementsOf(gemeas);

        Response segunda = listar(api, a, "?kind=INCOME&size=3&page=1&sort=name,desc");
        assertThat(nomes(segunda)).containsExactly("ZZ dois", "Salário", "Rendimentos");
        assertThat(segunda.jsonPath().getInt("page.totalPages")).isEqualTo(3);
        assertThat(nomes(listar(api, a, "?kind=TRANSFER"))).containsExactly("Transferência");
    }

    @Test
    void deve_recusar_com_409_o_nome_de_um_irmao_sem_olhar_a_caixa(ApiClient api) {
        // prova: unicidade entre irmãos, da pessoa e do sistema (G2, G3) · mata: índice sensível à caixa; raízes fora
        // do índice (sem NULLS NOT DISTINCT); só contra as da pessoa; kind na chave; unicidade global ou sem dono
        Conta a = entrar(api);
        String pai = nova(api, a, "Pets", "EXPENSE");
        filha(api, a, "Saúde do cão", "EXPENSE", pai);

        for (Response r : List.of(criar(api, a, "PETS", "EXPENSE"), criar(api, a, " pets ", "INCOME"),
                criar(api, a, "mercado", "EXPENSE"), criar(api, a, "SAÚDE", "EXPENSE"),
                criar(api, a, Map.of("name", "SAÚDE DO CÃO", "kind", "EXPENSE", "parentId", pai)))) {
            ProblemaHttp.exige(r, 409, "conflict", ROTA);
        }
        assertThat(minhas(a)).isEqualTo(2);
        // outro pai, a raiz e outra pessoa não são irmãos
        filha(api, a, "Mercado", "EXPENSE", pai);
        nova(api, a, "Saúde do cão", "EXPENSE");
        nova(api, entrar(api), "Pets", "EXPENSE");
    }

    @Test
    void deve_recusar_no_parent_id_o_pai_que_nao_serve_com_a_mesma_mensagem_para_o_alheio(ApiClient api) {
        // prova: um nível, mesmo kind e nada de outro dono · mata: neto aceito; kind divergente aceito; pai sem filtro
        // de dono ou de excluído; 404 no id do corpo; FK violada virando 500
        Conta a = entrar(api);
        Conta b = entrar(api);
        String pai = nova(api, a, "Pets", "EXPENSE");
        String subcategoria = filha(api, a, "Ração", "EXPENSE", pai);
        String alheia = nova(api, b, "Alheia", "EXPENSE");
        String apagada = nova(api, a, "Apagada", "EXPENSE");
        assertThat(excluir(api, a, apagada).statusCode()).isEqualTo(204);
        ApiClient hostil = ApiClient.semContrato(api.porta());

        List<Response> recusas = List.of(
                criar(hostil, a, Map.of("name", "X1", "kind", "EXPENSE", "parentId", UUID.randomUUID().toString())),
                criar(hostil, a, Map.of("name", "X2", "kind", "EXPENSE", "parentId", alheia)),
                criar(hostil, a, Map.of("name", "X3", "kind", "EXPENSE", "parentId", apagada)));
        recusas.forEach(r -> recusado(r, ROTA, "parentId"));
        assertThat(recusas).extracting(CategoriasE2E::erros).containsOnly(erros(recusas.get(0)));
        recusado(criar(hostil, a, Map.of("name", "X4", "kind", "EXPENSE", "parentId", subcategoria)), ROTA, "parentId");
        recusado(criar(hostil, a, Map.of("name", "X5", "kind", "INCOME", "parentId", pai)), ROTA, "parentId");
        recusado(criar(hostil, a, Map.of("name", "X6", "kind", "EXPENSE", "parentId",
                idDoSistema(api, a, "Transferência"))), ROTA, "parentId");
        assertThat(minhas(a)).isEqualTo(3);
    }

    @Test
    void deve_recusar_o_tipo_transferencia_e_o_nome_com_caractere_nulo_sem_gravar(ApiClient api) {
        // prova: a pessoa não cria TRANSFER e o texto hostil não chega ao banco · mata: TRANSFER aceito; U+0000 virando
        // 500; surrogate gravado como «?»
        Conta a = entrar(api);
        ApiClient hostil = ApiClient.semContrato(api.porta());

        recusado(criar(hostil, a, "Entre contas", "TRANSFER"), ROTA, "kind");
        for (String escape : List.of("\\u0000", "\\ud800")) {
            recusado(com(hostil, a).contentType("application/json")
                    .body("{\"name\":\"a" + escape + "b\",\"kind\":\"EXPENSE\"}").post(ROTA), ROTA, "name");
        }
        assertThat(minhas(a)).isZero();
    }

    @Test
    void deve_renomear_com_a_versao_certa_e_recusar_a_velha(ApiClient api) {
        // prova: If-Match, versão nova no corpo e na ETag · mata: sem subir version; sem where version; ETag velha;
        // 409 ao mudar só a caixa do próprio nome
        Conta a = entrar(api);
        String id = nova(api, a, "mercadinho", "EXPENSE");
        nova(api, a, "Pets", "EXPENSE");

        Response r = renomear(api, a, id, 0, "Mercadinho");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("ETag")).isEqualTo("\"1\"");
        assertThat(r.jsonPath().getMap("$")).containsEntry("name", "Mercadinho").containsEntry("version", 1)
                .containsEntry("kind", "EXPENSE");

        ProblemaHttp.exige(renomear(api, a, id, 0, "Velha"), 409, "conflict", ROTA + "/" + id);
        ProblemaHttp.exige(renomear(api, a, id, 1, "PETS"), 409, "conflict", ROTA + "/" + id);
        ProblemaHttp.exige(renomear(api, a, id, 1, "Lazer"), 409, "conflict", ROTA + "/" + id);
        assertThat(linha(id)).isEqualTo("Mercadinho:1:false");
    }

    @Test
    void deve_dar_409_na_do_sistema_e_404_na_alheia_sem_mudar_nada(ApiClient api) {
        // prova: sistema é visível e imutável; alheia não existe · mata: 403; 404 na do sistema; 409 (versão) antes do
        // 404 na alheia; PATCH ou DELETE sem filtro de dono
        Conta a = entrar(api);
        Conta b = entrar(api);
        String sistema = idDoSistema(api, a, "Lazer");
        String deA = nova(api, a, "Pets", "EXPENSE");

        ProblemaHttp.exige(renomear(api, a, sistema, 0, "Folga"), 409, "conflict", ROTA + "/" + sistema);
        ProblemaHttp.exige(excluir(api, a, sistema), 409, "conflict", ROTA + "/" + sistema);
        ProblemaHttp.exige(renomear(api, b, deA, 0, "Tomada"), 404, "not-found", ROTA + "/" + deA);
        ProblemaHttp.exige(renomear(api, b, deA, 9, "Tomada"), 404, "not-found", ROTA + "/" + deA);
        ProblemaHttp.exige(excluir(api, b, deA), 404, "not-found", ROTA + "/" + deA);

        assertThat(linha(sistema)).isEqualTo("Lazer:0:false");
        assertThat(linha(deA)).isEqualTo("Pets:0:false");
    }

    @Test
    void deve_excluir_logicamente_so_sem_subcategoria_viva_e_liberar_o_nome(ApiClient api) {
        // prova: DELETE lógico, 409 com filha viva, 404 na segunda vez · mata: delete físico; excluir o pai com filha;
        // filha excluída ainda travando o pai; índice sem where deleted_at is null
        Conta a = entrar(api);
        String pai = nova(api, a, "Pets", "EXPENSE");
        String filha = filha(api, a, "Ração", "EXPENSE", pai);

        ProblemaHttp.exige(excluir(api, a, pai), 409, "conflict", ROTA + "/" + pai);
        assertThat(excluir(api, a, filha).statusCode()).isEqualTo(204);
        assertThat(excluir(api, a, pai).statusCode()).isEqualTo(204);

        assertThat(linha(pai)).startsWith("Pets:").endsWith(":true");
        assertThat(nomes(listar(api, a, "?size=100"))).doesNotContain("Pets", "Ração").hasSize(17);
        ProblemaHttp.exige(excluir(api, a, pai), 404, "not-found", ROTA + "/" + pai);
        ProblemaHttp.exige(renomear(api, a, pai, 0, "Volta"), 404, "not-found", ROTA + "/" + pai);
        nova(api, a, "Pets", "EXPENSE");
    }

    @Test
    void deve_registrar_criar_editar_e_excluir_na_trilha_sem_o_nome(ApiClient api) {
        // prova: regra 9 · mata: trilha ausente numa das três; nome no details; recusa registrada
        Conta a = entrar(api);
        String id = nova(api, a, "test-nome-da-trilha", "EXPENSE");
        assertThat(renomear(api, a, id, 0, "test-outro-da-trilha").statusCode()).isEqualTo(200);
        assertThat(renomear(api, a, id, 0, "test-recusado").statusCode()).isEqualTo(409);
        assertThat(excluir(api, a, id).statusCode()).isEqualTo(204);

        List<Map<String, Object>> trilha = jdbc.queryForList("select action, entity_type, entity_id::text as entidade, "
                + "details::text as details from audit_log where actor_user_id = ? and action like 'CATEGORY%' "
                + "order by id", a.id());

        assertThat(trilha).extracting(l -> l.get("action"))
                .containsExactly("CATEGORY_CREATED", "CATEGORY_UPDATED", "CATEGORY_DELETED");
        assertThat(trilha).allSatisfy(l -> {
            assertThat(l).containsEntry("entity_type", "category").containsEntry("entidade", id);
            assertThat(String.valueOf(l.get("details"))).doesNotContain("test-");
        });
    }

    @Test
    void deve_recusar_no_renomear_o_nome_de_um_irmao_do_sistema_e_so_de_um_irmao(ApiClient api) {
        // prova: G2 no PATCH · mata: not exists do renomear sem lower; sem a condição do pai (a filha não poderia
        // ter nome de raiz do sistema)
        Conta a = entrar(api);
        String raiz = nova(api, a, "Pets", "EXPENSE");
        String subcategoria = filha(api, a, "Ração", "EXPENSE", raiz);

        ProblemaHttp.exige(renomear(api, a, raiz, 0, "sAÚDE"), 409, "conflict", ROTA + "/" + raiz);
        Response r = renomear(api, a, subcategoria, 0, "Mercado");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(linha(raiz)).isEqualTo("Pets:0:false");
    }

    @Test
    void deve_contar_no_total_so_as_vivas_e_as_de_quem_pede(ApiClient api) {
        // prova: o total tem o filtro da lista · mata: count sem deleted_at ou sem o dono
        Conta a = entrar(api);
        nova(api, entrar(api), "Alheia", "EXPENSE");
        assertThat(excluir(api, a, nova(api, a, "Apagada", "EXPENSE")).statusCode()).isEqualTo(204);

        assertThat(listar(api, a, "").jsonPath().getInt("page.totalElements")).isEqualTo(17);
    }

    @Test
    void deve_ordenar_sem_olhar_a_caixa_e_desempatar_por_id_nas_duas_direcoes(ApiClient api) {
        // prova: G4 · mata: order by name (a collation do banco é por byte); desempate por id desc ou ausente na
        // ordem inversa
        Conta a = entrar(api);
        String p1 = nova(api, a, "zzx b", "INCOME");
        String p2 = nova(api, a, "ZZX c", "INCOME");
        List<String> gemeas = List.of(filha(api, a, "zzz gêmea", "INCOME", p1),
                filha(api, a, "zzz gêmea", "INCOME", p2)).stream().sorted().toList();
        String doGemeas = "content.findAll { it.name == 'zzz gêmea' }.id";

        Response crescente = listar(api, a, "?kind=INCOME&size=100");
        Response inversa = listar(api, a, "?kind=INCOME&size=100&sort=name,desc");

        assertThat(nomes(crescente)).containsSubsequence("zzx b", "ZZX c");
        assertThat(nomes(inversa)).containsSubsequence("ZZX c", "zzx b");
        assertThat(inversa.jsonPath().getList(doGemeas, String.class)).containsExactlyElementsOf(gemeas);
    }

    @Test
    void deve_aceitar_o_exemplo_de_pedido_que_o_contrato_publica(ApiClient api) {
        // prova: todo exemplo é aceito pela própria rota · mata: exemplo com nome do sistema (409), com TRANSFER ou com
        // um parentId de mentira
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
