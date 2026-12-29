package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.jayway.jsonpath.JsonPath;
import io.restassured.builder.ResponseBuilder;
import io.restassured.http.Header;
import io.restassured.http.Headers;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0016, {@code GET /api/v1/admin/users} de ponta a ponta. O banco é o da suíte inteira: cada caso semeia contas com uma
 * marca própria no nome e filtra por ela; no fim apaga as que semeou e tira o {@code ADMIN} das que promoveu.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class AdminUsersE2E {

    private static final String ROTA = "/api/v1/admin/users";
    private static final String ACAO = "ADMIN_USERS_LISTED";
    private static final String HASH = "test-hash-que-nunca-sai-da-listagem";
    private static final Instant BASE = Instant.parse("2020-03-04T05:06:07.123456Z");

    @Autowired
    JdbcTemplate jdbc;

    private final List<UUID> semeados = new ArrayList<>();
    private final List<UUID> promovidos = new ArrayList<>();

    private record Conta(UUID id, String email, String access) {
    }

    @AfterEach
    void limpar() {
        semeados.forEach(id -> jdbc.update("delete from users where id = ?", id));
        promovidos.forEach(id -> jdbc.update("update users set roles = array['USER']::text[] where id = ?", id));
    }

    // ---- apoio -------------------------------------------------------------------------------------------------

    private static Conta entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return new Conta(UUID.fromString(c.jsonPath().getString("id")), email, r.jsonPath().getString("accessToken"));
    }

    /** Promovido DEPOIS do login: o papel que vale é o do banco, não o do token. */
    private Conta admin(ApiClient api) {
        Conta conta = entrar(api);
        promovidos.add(conta.id());
        jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = ?", conta.id());
        return conta;
    }

    private static String marca() {
        return "test-m" + UUID.randomUUID().toString().substring(0, 8);
    }

    private UUID semear(UUID id, String email, String nome, String status, Instant criadoEm) {
        Timestamp quando = Timestamp.from(criadoEm);
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version, deleted_at) values (?, ?, ?, ?, array['USER']::text[], ?, 'pt-BR', "
                + "'America/Sao_Paulo', ?, ?, 0, case when ? = 'PENDING_DELETION' then now() end)",
                id, email, HASH, nome, status, quando, quando, status);
        semeados.add(id);
        return id;
    }

    private UUID semear(String email, String nome, String status, Instant criadoEm) {
        return semear(UUID.randomUUID(), email, nome, status, criadoEm);
    }

    private UUID semear(String marca, String nome) {
        return semear(marca() + "@exemplo.com", marca + " " + nome, "ACTIVE", BASE);
    }

    private static RequestSpecification com(ApiClient api, Conta conta) {
        return api.requisicao().header("Authorization", "Bearer " + conta.access());
    }

    /** {@code pares} é nome, valor, nome, valor. O pedido e a resposta são validados contra o contrato. */
    private static Response listar(ApiClient api, Conta conta, Object... pares) {
        RequestSpecification pedido = com(api, conta);
        for (int i = 0; i < pares.length; i += 2) {
            pedido = pedido.queryParam((String) pares[i], pares[i + 1]);
        }
        Response r = pedido.get(ROTA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r;
    }

    private static List<UUID> ids(Response r) {
        return r.jsonPath().getList("content.id", String.class).stream().map(UUID::fromString).toList();
    }

    private static long total(Response r) {
        return r.jsonPath().getLong("page.totalElements");
    }

    private long auditadas(Conta conta) {
        return jdbc.queryForObject("select count(*) from audit_log where actor_user_id = ? and action = ?", Long.class,
                conta.id(), ACAO);
    }

    // ---- forma da resposta -------------------------------------------------------------------------------------

    @Test
    void deve_devolver_so_os_seis_campos_com_o_email_inteiro_quando_o_admin_lista(ApiClient api) {
        // prova: a forma do corpo e nada derivado da senha · mata: hash, carimbo, version, locale ou deletedAt na
        // resposta; e-mail mascarado; createdAt trocado por updatedAt ou sem os microssegundos
        Conta admin = admin(api);
        String m = marca();
        String email = m + "@exemplo.com";
        UUID ana = semear(email, m + " Ana", "ACTIVE", BASE);
        jdbc.update("update users set updated_at = now() where id = ?", ana);

        Response r = listar(api, admin, "q", m);

        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.header("Set-Cookie")).isNull();
        assertThat(r.jsonPath().getMap("$")).containsOnlyKeys("content", "page");
        assertThat(r.jsonPath().getMap("page")).containsOnlyKeys("number", "size", "totalElements", "totalPages");
        assertThat(r.jsonPath().getMap("content[0]")).containsOnlyKeys("id", "email", "displayName", "roles", "status",
                "createdAt");
        assertThat(r.jsonPath().getString("content[0].id")).isEqualTo(ana.toString());
        assertThat(r.jsonPath().getString("content[0].email")).isEqualTo(email);
        assertThat(r.jsonPath().getString("content[0].displayName")).isEqualTo(m + " Ana");
        assertThat(r.jsonPath().getList("content[0].roles", String.class)).containsExactly("USER");
        assertThat(r.jsonPath().getString("content[0].status")).isEqualTo("ACTIVE");
        assertThat(Instant.parse(r.jsonPath().getString("content[0].createdAt"))).isEqualTo(BASE);
        assertThat(r.asString()).doesNotContain(HASH).doesNotContain("argon2");
    }

    @Test
    void deve_listar_todas_as_contas_inclusive_a_que_aguarda_exclusao_quando_nao_ha_filtro(ApiClient api) {
        // prova: sem filtro, entra toda linha de users · mata: «deleted_at is null» ou «status = 'ACTIVE'» copiados das
        // outras consultas; size padrão diferente de 20
        Conta admin = admin(api);
        String m = marca();
        semear(m + "@exemplo.com", m + " Saindo", "PENDING_DELETION", BASE);

        Response r = listar(api, admin);

        long linhas = jdbc.queryForObject("select count(*) from users", Long.class);
        assertThat(total(r)).isEqualTo(linhas);
        assertThat(r.jsonPath().getInt("page.size")).isEqualTo(20);
        assertThat(r.jsonPath().getInt("page.number")).isZero();
        assertThat(ids(r)).hasSize((int) Math.min(20, linhas));
        assertThat(r.asString()).doesNotContain(HASH).doesNotContain("argon2");
    }

    @Test
    void deve_mostrar_as_duas_contas_quando_o_email_foi_recadastrado_durante_a_carencia(ApiClient api) {
        // prova: o índice de e-mail é parcial; as duas linhas aparecem, cada uma com o seu status · mata: distinct ou
        // agrupamento por e-mail; esconder a PENDING_DELETION
        Conta admin = admin(api);
        String m = marca();
        String email = m + "@exemplo.com";
        UUID antiga = semear(email, m + " Antiga", "PENDING_DELETION", BASE);
        UUID nova = semear(email, m + " Nova", "ACTIVE", BASE.plusSeconds(1));

        Response r = listar(api, admin, "q", email);

        assertThat(ids(r)).containsExactly(antiga, nova);
        assertThat(r.jsonPath().getList("content.status", String.class)).containsExactly("PENDING_DELETION", "ACTIVE");
    }

    // ---- filtros ------------------------------------------------------------------------------------------------

    @Test
    void deve_filtrar_por_trecho_do_email_ou_do_nome_sem_olhar_a_caixa_quando_vem_q(ApiClient api) {
        // prova: q casa no meio, no e-mail ou no nome, como o citext compara · mata: só prefixo; só um dos dois campos;
        // comparação com caixa; minúsculas feitas em Java no locale tr da suíte (I vira ı)
        Conta admin = admin(api);
        String m = marca();
        UUID porEmail = semear(m + "-ivan@exemplo.com", "Teste Sem Marca", "ACTIVE", BASE);
        UUID porNome = semear(marca() + "@exemplo.com", "Teste José " + m + " Inês", "ACTIVE", BASE.plusSeconds(1));

        assertThat(ids(listar(api, admin, "q", m))).containsExactly(porEmail, porNome);
        assertThat(ids(listar(api, admin, "q", m.toUpperCase(java.util.Locale.ROOT) + "-IVAN@EXEMPLO")))
                .containsExactly(porEmail);
        assertThat(ids(listar(api, admin, "q", "JOSÉ " + m.toUpperCase(java.util.Locale.ROOT) + " INÊS")))
                .containsExactly(porNome);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "100%|100Z", "a_b|aXb", "c\\d|cd", "o'x|ox", "%|Z"})
    void deve_tratar_curinga_e_barra_como_texto_quando_vem_em_q(String literal, String isca, ApiClient api) {
        // prova: %, _ e \ são caracteres comuns, e aspa não quebra a consulta · mata: like sem escape; q concatenado no
        // SQL
        Conta admin = admin(api);
        String m = marca();
        UUID certo = semear(m, literal);
        semear(m, isca);

        Response r = listar(api, admin, "q", m + " " + literal);

        assertThat(ids(r)).containsExactly(certo);
        assertThat(total(r)).isEqualTo(1);
    }

    @Test
    void deve_filtrar_por_status_e_somar_com_o_q_quando_vem_status(ApiClient api) {
        // prova: status exato, E com q · mata: status ignorado; OU no lugar de E; total sem o filtro
        Conta admin = admin(api);
        String m = marca();
        UUID ativa = semear(m + "a@exemplo.com", m + " A", "ACTIVE", BASE);
        UUID travada = semear(m + "b@exemplo.com", m + " B", "LOCKED", BASE.plusSeconds(1));
        UUID saindo = semear(m + "c@exemplo.com", m + " C", "PENDING_DELETION", BASE.plusSeconds(2));

        assertThat(ids(listar(api, admin, "q", m, "status", "ACTIVE"))).containsExactly(ativa);
        assertThat(ids(listar(api, admin, "q", m, "status", "LOCKED"))).containsExactly(travada);
        Response r = listar(api, admin, "q", m, "status", "PENDING_DELETION");
        assertThat(ids(r)).containsExactly(saindo);
        assertThat(total(r)).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {"q|\"\"", "q|\"   \"", "status|\"\""})
    void deve_ignorar_o_filtro_quando_vem_vazio_ou_em_branco(String parametro, String valor, ApiClient api) {
        // prova: campo de busca limpo na tela não é erro nem esconde todo mundo · mata: 400; 500; filtro por texto vazio
        // de status; q em branco procurado ao pé da letra
        Conta admin = admin(api);
        String m = marca();
        semear(m + "@exemplo.com", m, "ACTIVE", BASE);

        Response r = com(ApiClient.semContrato(api.porta()), admin).queryParam(parametro, valor).get(ROTA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(total(r)).isEqualTo(jdbc.queryForObject("select count(*) from users", Long.class));
    }

    // ---- ordem e páginas ---------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "\"\"|0,1,2", "createdAt|0,1,2", "createdAt,desc|2,1,0", "email|1,2,0", "email,desc|0,2,1",
        "displayName|2,0,1", "displayName,DESC|1,0,2"})
    void deve_ordenar_pelo_campo_da_lista_branca_sem_olhar_a_caixa_quando_vem_sort(String sort, String ordem,
            ApiClient api) {
        // prova: os três campos, as duas direções e o padrão createdAt,asc · mata: sort ignorado; direção ignorada;
        // padrão descendente; nome ou e-mail ordenados com a caixa
        Conta admin = admin(api);
        String m = marca();
        List<UUID> contas = List.of(
                semear("C-" + m + "@exemplo.com", m + " b", "ACTIVE", BASE),
                semear("a-" + m + "@exemplo.com", m + " C", "ACTIVE", BASE.plusSeconds(1)),
                semear("B-" + m + "@exemplo.com", m + " a", "ACTIVE", BASE.plusSeconds(2)));
        List<UUID> esperada = java.util.Arrays.stream(ordem.split(",")).map(i -> contas.get(Integer.parseInt(i)))
                .toList();

        Response r = sort.isEmpty() ? listar(api, admin, "q", m) : listar(api, admin, "q", m, "sort", sort);

        assertThat(ids(r)).containsExactlyElementsOf(esperada);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"createdAt,asc", "createdAt,desc", "displayName,desc", "email,asc"})
    void deve_desempatar_por_id_crescente_e_nao_repetir_nem_pular_quando_percorre_as_paginas(String sort,
            ApiClient api) {
        // prova: com chave igual, a página seguinte continua de onde a anterior parou · mata: sem desempate; desempate
        // que segue a direção; offset = page em vez de page * size
        Conta admin = admin(api);
        String m = marca();
        List<UUID> ordenados = java.util.stream.Stream.generate(UUID::randomUUID).limit(7)
                .sorted(java.util.Comparator.comparing(UUID::toString)).toList();
        // gravados fora de ordem, todos com a mesma data, o mesmo nome e o mesmo e-mail (só PENDING_DELETION repete)
        for (int i : new int[] {4, 6, 1, 5, 0, 3, 2}) {
            semear(ordenados.get(i), m + "@exemplo.com", m, "PENDING_DELETION", BASE);
        }

        List<UUID> vistos = new ArrayList<>();
        for (int pagina = 0; pagina < 4; pagina++) {
            Response r = listar(api, admin, "q", m, "sort", sort, "size", 2, "page", pagina);
            assertThat(total(r)).isEqualTo(7);
            assertThat(r.jsonPath().getInt("page.totalPages")).isEqualTo(4);
            assertThat(r.jsonPath().getInt("page.number")).isEqualTo(pagina);
            vistos.addAll(ids(r));
        }

        assertThat(vistos).containsExactlyElementsOf(ordenados);
    }

    @Test
    void deve_nao_repetir_quando_uma_conta_nasce_entre_duas_paginas(ApiClient api) {
        // prova: na ordem padrão, quem chega depois vai para o fim · mata: padrão createdAt,desc (empurra a fila)
        Conta admin = admin(api);
        String m = marca();
        UUID um = semear(m + "1@exemplo.com", m, "ACTIVE", BASE);
        UUID dois = semear(m + "2@exemplo.com", m, "ACTIVE", BASE.plusSeconds(1));

        List<UUID> vistos = new ArrayList<>(ids(listar(api, admin, "q", m, "size", 1, "page", 0)));
        UUID tres = semear(m + "3@exemplo.com", m, "ACTIVE", BASE.plusSeconds(2));
        vistos.addAll(ids(listar(api, admin, "q", m, "size", 1, "page", 1)));
        vistos.addAll(ids(listar(api, admin, "q", m, "size", 1, "page", 2)));

        assertThat(vistos).containsExactly(um, dois, tres);
    }

    @ParameterizedTest
    @CsvSource({"1,100", "2147483647,100", "2147483647,1"})
    void deve_devolver_pagina_vazia_com_o_total_certo_quando_passa_do_fim(int pagina, int tamanho, ApiClient api) {
        // prova: passar do fim não é erro e não zera o total · mata: count(*) over() na própria página; offset em int
        // (estoura e vira 500)
        Conta admin = admin(api);
        String m = marca();
        semear(m, "um");

        Response r = listar(api, admin, "q", m, "page", pagina, "size", tamanho);

        assertThat(ids(r)).isEmpty();
        assertThat(total(r)).isEqualTo(1);
        assertThat(r.jsonPath().getInt("page.totalPages")).isEqualTo(1);
        assertThat(r.jsonPath().getInt("page.number")).isEqualTo(pagina);
    }

    // ---- entrada inválida --------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "size|101|size", "size|0|size", "size|abc|size", "page|-1|page", "page|2147483648|page",
        "sort|passwordHash|sort", "sort|password_hash,asc|sort", "sort|status|sort", "sort|id|sort",
        "sort|created_at|sort", "sort|email,sideways|sort", "sort|email;drop table users|sort",
        "status|DELETED|status", "status|ACTIVE' or '1'='1|status"})
    void deve_responder_400_no_parametro_errado_e_nao_auditar_quando_a_entrada_e_invalida(String parametro,
            String valor, String campo, ApiClient api) {
        // prova: fora da lista é recusa, sem efeito · mata: sort repassado ao ORDER BY; teto do size ignorado; status
        // desconhecido virando «sem filtro» ou 500; auditar antes de validar
        Conta admin = admin(api);

        Response r = com(ApiClient.semContrato(api.porta()), admin).queryParam(parametro, valor).get(ROTA);

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(r)).containsExactly(campo);
        assertThat(auditadas(admin)).isZero();
    }

    @Test
    void deve_recusar_q_com_caractere_nulo_ou_longo_demais_e_aceitar_o_de_254(ApiClient api) {
        // prova: U+0000 e q sem limite não chegam ao Postgres · mata: 500 do driver; sem teto; teto menor que o e-mail
        Conta admin = admin(api);
        ApiClient cru = ApiClient.semContrato(api.porta());

        for (String q : List.of("test\u0000x", "\u0000", "a".repeat(255))) {
            Response r = com(cru, admin).queryParam("q", q).get(ROTA);
            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(ProblemaHttp.campos(r)).containsExactly("q");
        }
        assertThat(auditadas(admin)).isZero();
        assertThat(total(listar(api, admin, "q", "a".repeat(254)))).isZero();
    }

    // ---- quem pode ---------------------------------------------------------------------------------------------

    @Test
    void deve_responder_403_sem_dado_e_sem_auditoria_quando_quem_pede_e_usuario(ApiClient api) {
        // prova: item (c) da matriz, sem efeito colateral · mata: rota só authenticated(); 404 no lugar do 403; validar a
        // página antes do papel; HEAD liberado (executaria a consulta)
        Conta usuario = entrar(api);
        ApiClient cru = ApiClient.semContrato(api.porta());

        Response r = com(cru, usuario).get(ROTA);
        Response invalido = com(cru, usuario).queryParam("size", 101).get(ROTA);
        Response cabeca = com(cru, usuario).head(ROTA);

        ProblemaHttp.exige(r, 403, "forbidden", ROTA);
        assertThat(r.asString()).doesNotContain("content").doesNotContain("@");
        ProblemaHttp.exige(invalido, 403, "forbidden", ROTA);
        assertThat(cabeca.statusCode()).isEqualTo(403);
        assertThat(auditadas(usuario)).isZero();
    }

    @Test
    void deve_responder_401_unauthenticated_sem_bearer_ou_com_bearer_ruim(ApiClient api) {
        // prova: sem credencial é 401, não 403 · mata: rota no permitAll; anônimo tratado como papel insuficiente
        ApiClient cru = ApiClient.semContrato(api.porta());

        ProblemaHttp.exige(cru.requisicao().get(ROTA), 401, "unauthenticated", ROTA);
        ProblemaHttp.exige(cru.requisicao().header("Authorization", "Bearer test-lixo").get(ROTA), 401,
                "unauthenticated", ROTA);
    }

    @Test
    void deve_valer_o_papel_e_o_status_de_agora_quando_o_admin_muda_com_o_token_ainda_valido(ApiClient api) {
        // prova: rebaixado é 403 e bloqueado ou excluído é 401 no pedido seguinte, com o mesmo token (M-0029) · mata:
        // papel lido da claim; papel em cache
        Conta admin = admin(api);
        ApiClient cru = ApiClient.semContrato(api.porta());
        listar(api, admin);

        jdbc.update("update users set roles = array['USER']::text[] where id = ?", admin.id());
        ProblemaHttp.exige(com(cru, admin).get(ROTA), 403, "forbidden", ROTA);

        jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = ?", admin.id());
        listar(api, admin);

        for (String status : List.of("LOCKED", "PENDING_DELETION")) {
            jdbc.update("update users set status = ? where id = ?", status, admin.id());
            ProblemaHttp.exige(com(cru, admin).get(ROTA), 401, "unauthenticated", ROTA);
        }
        jdbc.update("update users set status = 'ACTIVE' where id = ?", admin.id());

        assertThat(auditadas(admin)).as("só as duas consultas atendidas").isEqualTo(2);
    }

    // ---- trilha e log ------------------------------------------------------------------------------------------

    @Test
    void deve_auditar_cada_consulta_sem_dado_pessoal_quando_atende(ApiClient api) {
        // prova: quem consultou, como e quantos viu; nunca o texto buscado nem quem foi visto · mata: sem trilha; q ou
        // e-mail em details; ator trocado; uma linha por conta listada
        Conta admin = admin(api);
        String m = marca();
        semear(m, "um");
        semear(m, "dois");
        semear(m, "tres");

        listar(api, admin, "q", m, "status", "ACTIVE", "sort", "email,desc", "size", 2, "page", 1);

        assertThat(auditadas(admin)).isEqualTo(1);
        Map<String, Object> linha = jdbc.queryForMap("select entity_type, entity_id, ip_hash, details::text as details "
                + "from audit_log where actor_user_id = ? and action = ?", admin.id(), ACAO);
        assertThat(linha.get("entity_type")).isEqualTo("user");
        assertThat(linha.get("entity_id")).isNull();
        assertThat(linha.get("ip_hash")).isNotNull();
        Map<String, Object> detalhes = JsonPath.read((String) linha.get("details"), "$");
        assertThat(detalhes).containsExactlyInAnyOrderEntriesOf(Map.of("page", 1, "size", 2, "sort", "email,desc",
                "status", "ACTIVE", "search", true, "results", 1));
    }

    @Test
    void deve_auditar_o_padrao_quando_a_consulta_nao_traz_parametro(ApiClient api) {
        // prova: a ordem efetiva vai para a trilha mesmo sem pedido · mata: sort nulo; search sempre true; status
        // inventado
        Conta admin = admin(api);

        Response r = listar(api, admin);

        Map<String, Object> detalhes = JsonPath.read(jdbc.queryForObject(
                "select details::text from audit_log where actor_user_id = ? and action = ?", String.class, admin.id(),
                ACAO), "$");
        assertThat(detalhes).containsExactlyInAnyOrderEntriesOf(Map.of("page", 0, "size", 20, "sort",
                "createdAt,asc", "search", false, "results", ids(r).size()));
    }

    @Test
    void deve_nao_entregar_a_lista_quando_a_trilha_nao_grava(ApiClient api) {
        // prova: consulta sem rastro não sai · mata: auditoria engolida num try; auditoria depois de responder
        Conta admin = admin(api);
        String m = marca();
        semear(m, "um");
        jdbc.execute("create or replace function test_trilha_recusa() returns trigger language plpgsql as "
                + "$$ begin raise exception 'test: trilha fora'; end $$");
        jdbc.execute("create trigger test_trilha_recusa before insert on audit_log for each row "
                + "when (new.action = 'ADMIN_USERS_LISTED') execute function test_trilha_recusa()");
        try {
            Response r = com(ApiClient.semContrato(api.porta()), admin).queryParam("q", m).get(ROTA);

            ProblemaHttp.exige(r, 500, "internal", ROTA);
            assertThat(r.asString()).doesNotContain(m);
        } finally {
            jdbc.execute("drop trigger test_trilha_recusa on audit_log");
            jdbc.execute("drop function test_trilha_recusa()");
        }
    }

    @Test
    void deve_deixar_o_texto_buscado_e_as_contas_fora_do_log_quando_atende_e_quando_recusa(ApiClient api,
            CapturedOutput saida) {
        // prova: q costuma ser nome ou e-mail de gente · mata: LOG da query string, do comando ou do resultado
        Conta admin = admin(api);
        String m = marca();
        String email = m + "@exemplo.com";
        semear(email, "Teste Segredo " + m, "ACTIVE", BASE);
        ApiClient cru = ApiClient.semContrato(api.porta());

        assertThat(total(listar(api, admin, "q", m))).isEqualTo(1);
        assertThat(com(cru, admin).queryParam("q", m + "\u0000").get(ROTA).statusCode()).isEqualTo(400);
        assertThat(com(cru, admin).queryParam("q", m).queryParam("sort", "x").get(ROTA).statusCode()).isEqualTo(400);

        assertThat(saida.getAll()).doesNotContain(m);
    }

    // ---- consulta que o contêiner não decodifica (emenda do 1º confronto) --------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "q=%s%%20Segredo%%zz", "q=%s%%FF", "q=%s%%ED%%A0%%80", "q=%s%%", "q=test&x=%s%%zz"})
    void deve_responder_400_request_rejected_sem_o_valor_no_log_quando_a_consulta_nao_decodifica(String molde,
            ApiClient api, CapturedOutput saida) throws IOException {
        // prova: recusa do pedido inteiro, sem o valor no corpo, no log ou na trilha; quem não é ADMIN nem chega lá ·
        // mata: sem o handler (500 e a mensagem do Tomcat no ERROR); handler que loga a exceção; status 500; validation
        // com errors[]; query no instance; corpo com o valor; papel conferido depois de ler os parâmetros
        Conta admin = admin(api);
        Conta usuario = entrar(api);
        String m = marca();
        String consulta = String.format(molde, m);

        Response doAdmin = porSocket(api, admin, consulta);
        Response doUsuario = porSocket(api, usuario, consulta);

        assertAll(
                () -> ProblemaHttp.exige(doAdmin, 400, "request-rejected", ROTA),
                () -> ProblemaHttp.exige(doUsuario, 403, "forbidden", ROTA),
                () -> assertThat(doAdmin.asString()).as("corpo do ADMIN").doesNotContain(m),
                () -> assertThat(doUsuario.asString()).as("corpo do USER").doesNotContain(m),
                () -> assertThat(saida.getAll().contains(m)).as("o valor apareceu no log").isFalse(),
                () -> assertThat(auditadas(admin)).isZero(),
                () -> assertThat(auditadas(usuario)).isZero());
    }

    /**
     * O pedido como foi escrito: o cliente HTTP recodificaria o {@code %} e o {@code URI} do Java recusaria o
     * {@code %zz}. Vai em HTTP/1.0 para a resposta não vir em pedaços.
     */
    private static Response porSocket(ApiClient api, Conta conta, String consulta) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", api.porta())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + ROTA + "?" + consulta + " HTTP/1.0\r\nHost: localhost\r\n"
                    + "Authorization: Bearer " + conta.access() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String[] partes = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    .split("\r\n\r\n", 2);
            String[] linhas = partes[0].split("\r\n");
            ResponseBuilder resposta = new ResponseBuilder()
                    .setStatusCode(Integer.parseInt(linhas[0].split(" ")[1]))
                    .setBody(partes[1]);
            List<Header> cabecalhos = new ArrayList<>();
            for (int i = 1; i < linhas.length; i++) {
                String[] par = linhas[i].split(":", 2);
                cabecalhos.add(new Header(par[0], par[1].trim()));
                if (par[0].equalsIgnoreCase("Content-Type")) {
                    resposta.setContentType(par[1].trim());
                }
            }
            return resposta.setHeaders(new Headers(cabecalhos)).build();
        }
    }
}
