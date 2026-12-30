package com.fintrack.transactions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.Repo;
import io.restassured.builder.ResponseBuilder;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0050: a busca de ponta a ponta. Cada caso tem usuário próprio. As linhas entram direto no banco, que é o único modo
 * de ter pendentes, futuras, ids escolhidos e a hora no microssegundo.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class TransacoesBuscaE2E {

    private static final String ROTA = "/api/v1/transactions";
    private static final String CONTAS = "/api/v1/accounts";
    private static final String CATEGORIAS = "/api/v1/categories";
    private static final String EU = "/api/v1/users/me";
    /** As do sistema, com id fixo na V11. */
    private static final String ALIMENTACAO = "01940000-0000-7000-8000-000000000001";
    private static final String TRANSFERENCIA = "01940000-0000-7000-8000-000000000017";

    @Autowired
    JdbcTemplate jdbc;

    private record Sessao(UUID usuario, String access) {
    }

    /** Uma linha a semear; o que não se troca é igual em todas. */
    private static final class Linha {
        private UUID id = UUID.randomUUID();
        private final String descricao;
        private String conta;
        private String categoria;
        private String valor = "50.00";
        private String direcao = "DEBIT";
        private String status = "POSTED";
        private Instant quando = Instant.parse("2026-03-15T12:00:00Z");
        private String estabelecimento;
        private String nota;
        private boolean excluida;

        private Linha(String descricao, String conta) {
            this.descricao = descricao;
            this.conta = conta;
        }
    }

    private UUID semear(Sessao s, Linha l) {
        OffsetDateTime agora = OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, merchant_name, category_id, category_source, origin, notes, international, "
                + "created_at, updated_at, created_by, version, deleted_at) values (?, ?, cast(? as uuid), "
                + "cast(? as numeric), 'BRL', ?, ?, ?, ?, ?, cast(? as uuid), ?, 'MANUAL', ?, false, ?, ?, ?, 0, ?)",
                l.id, s.usuario(), l.conta, l.valor, l.direcao, l.status, l.quando.atOffset(ZoneOffset.UTC),
                l.descricao, l.estabelecimento, l.categoria, l.categoria == null ? "NONE" : "USER", l.nota, agora,
                agora, s.usuario(), l.excluida ? agora : null);
        return l.id;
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

    private static RequestSpecification pedido(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    private static String criado(ApiClient api, Sessao s, String rota, Map<String, Object> corpo) {
        Response r = pedido(api, s).contentType("application/json").body(Cadastros.json(corpo)).post(rota);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return r.jsonPath().getString("id");
    }

    private static String conta(ApiClient api, Sessao s) {
        return criado(api, s, CONTAS, Map.of("type", "CHECKING", "name", "Teste",
                "openingBalance", Map.of("amount", "100.00", "currency", "BRL")));
    }

    private static String categoria(ApiClient api, Sessao s) {
        return criado(api, s, CATEGORIAS, Map.of("name", "Teste " + UUID.randomUUID(), "kind", "EXPENSE"));
    }

    private static Response excluir(ApiClient api, Sessao s, String caminho) {
        return pedido(api, s).delete(caminho);
    }

    /** A busca com os pares nome e valor dados; 100 itens cabem em qualquer caso daqui. */
    private static Response buscar(ApiClient api, Sessao s, String... filtros) {
        RequestSpecification pedido = pedido(api, s);
        boolean comTamanho = false;
        for (int i = 0; i < filtros.length; i += 2) {
            pedido = pedido.queryParam(filtros[i], filtros[i + 1]);
            comTamanho |= filtros[i].equals("size");
        }
        return (comTamanho ? pedido : pedido.queryParam("size", "100")).get(ROTA);
    }

    private static List<String> descricoes(Response r) {
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r.jsonPath().getList("content.description");
    }

    private static long total(Response r) {
        return r.jsonPath().getLong("page.totalElements");
    }

    /** Os itens e o total têm de contar a mesma história: a contagem usa os mesmos filtros da página. */
    private static void exigeAchados(Response r, Object contexto, List<String> esperados) {
        assertAll(
                () -> assertThat(descricoes(r)).as("itens de %s", contexto)
                        .containsExactlyInAnyOrderElementsOf(esperados),
                () -> assertThat(total(r)).as("total de %s", contexto).isEqualTo(esperados.size()));
    }

    @Test
    void deve_aplicar_cada_filtro_sozinho_em_par_e_todos_juntos_na_pagina_e_na_contagem(ApiClient api) {
        // prova: 9 filtros, os 36 pares e os 9 juntos sobre uma linha que passa em todos e uma que falha em cada um ·
        // mata: filtro ignorado, somado com OU ou fora da contagem; excluída ou de outra pessoa contada
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String minha = conta(api, a);
        String outra = conta(api, a);
        String categoria = categoria(api, a);
        Map<String, String> filtros = new LinkedHashMap<>();
        filtros.put("from", "2026-03-10");
        filtros.put("to", "2026-03-20");
        filtros.put("accountId", minha);
        filtros.put("categoryId", categoria);
        filtros.put("minAmount", "40.00");
        filtros.put("maxAmount", "60.00");
        filtros.put("q", "alvo");
        filtros.put("status", "POSTED");
        filtros.put("direction", "DEBIT");

        List<String> todas = new ArrayList<>(List.of("passa em todos"));
        filtros.keySet().forEach(nome -> todas.add("falha em " + nome));
        for (String descricao : todas) {
            Linha l = new Linha(descricao, minha);
            l.categoria = categoria;
            l.estabelecimento = "Teste Alvo";
            switch (descricao.substring(descricao.lastIndexOf(' ') + 1)) {
                case "from" -> l.quando = Instant.parse("2026-03-01T12:00:00Z");
                case "to" -> l.quando = Instant.parse("2026-03-30T12:00:00Z");
                case "accountId" -> l.conta = outra;
                case "categoryId" -> l.categoria = ALIMENTACAO;
                case "minAmount" -> l.valor = "39.99";
                case "maxAmount" -> l.valor = "60.01";
                case "q" -> l.estabelecimento = "Teste Outro";
                case "status" -> l.status = "PENDING";
                case "direction" -> l.direcao = "CREDIT";
                default -> { }
            }
            semear(a, l);
        }
        Linha excluida = new Linha("excluida", minha);
        excluida.categoria = categoria;
        excluida.estabelecimento = "Teste Alvo";
        excluida.excluida = true;
        semear(a, excluida);
        Linha alheia = new Linha("de outra pessoa", conta(api, b));
        alheia.categoria = categoria;
        alheia.estabelecimento = "Teste Alvo";
        semear(b, alheia);

        exigeAchados(buscar(api, a), "nenhum filtro", todas);
        List<String> nomes = List.copyOf(filtros.keySet());
        for (int i = 0; i < nomes.size(); i++) {
            for (int j = i; j < nomes.size(); j++) {
                String um = nomes.get(i);
                String dois = nomes.get(j);
                String[] pares = um.equals(dois) ? new String[] {um, filtros.get(um)}
                        : new String[] {um, filtros.get(um), dois, filtros.get(dois)};
                exigeAchados(buscar(api, a, pares), um + " + " + dois, todas.stream()
                        .filter(d -> !d.equals("falha em " + um) && !d.equals("falha em " + dois)).toList());
            }
        }
        String[] juntos = filtros.entrySet().stream().flatMap(e -> Stream.of(e.getKey(), e.getValue()))
                .toArray(String[]::new);
        exigeAchados(buscar(api, a, juntos), "os nove", List.of("passa em todos"));
    }

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2026-01-10, 2026-01-10T03:00:00Z, 2026-01-11T03:00:00Z",
        "America/Sao_Paulo, 2018-11-04, 2018-11-04T03:00:00Z, 2018-11-05T02:00:00Z",
        "America/Sao_Paulo, 2019-02-16, 2019-02-16T02:00:00Z, 2019-02-17T03:00:00Z",
        "Asia/Kathmandu, 2026-01-10, 2026-01-09T18:15:00Z, 2026-01-10T18:15:00Z"})
    void deve_contar_o_dia_inteiro_no_fuso_do_perfil_ate_o_microssegundo(String fuso, String dia, Instant inicio,
            Instant fim, ApiClient api) {
        // prova: from e to inclusivos no fuso do perfil, com horário de verão e deslocamento quebrado · mata: UTC ou
        // fuso fixo; dia de 24 h; to à meia-noite do próprio dia; limite com `<=`; borda truncada em segundos
        Sessao s = entrar(api);
        String etag = pedido(api, s).get(EU).header("ETag");
        assertThat(pedido(api, s).header("If-Match", etag).contentType("application/json")
                .body(Cadastros.json(Map.of("timezone", fuso))).patch(EU).statusCode()).isEqualTo(200);
        String conta = conta(api, s);
        for (var borda : Map.of("antes", inicio.minus(1, ChronoUnit.MICROS), "inicio", inicio,
                "fim", fim.minus(1, ChronoUnit.MICROS), "depois", fim).entrySet()) {
            Linha l = new Linha(borda.getKey(), conta);
            l.quando = borda.getValue();
            semear(s, l);
        }

        exigeAchados(buscar(api, s, "from", dia, "to", dia), "o dia", List.of("inicio", "fim"));
        exigeAchados(buscar(api, s, "from", dia), "só from", List.of("inicio", "fim", "depois"));
        exigeAchados(buscar(api, s, "to", dia), "só to", List.of("antes", "inicio", "fim"));
    }

    @Test
    void deve_incluir_os_extremos_de_valor_e_de_data_e_mostrar_a_futura(ApiClient api) {
        // prova: valores inclusivos comparados como número, datas extremas e futuras · mata: `>` no lugar de `>=`;
        // comparação como texto; hoje como teto implícito; 500 no ano 9999
        Sessao s = entrar(api);
        String conta = conta(api, s);
        for (String valor : List.of("9.00", "10.00", "10.01", "100.00")) {
            Linha l = new Linha(valor, conta);
            l.valor = valor;
            semear(s, l);
        }
        Linha futura = new Linha("futura", conta);
        futura.quando = Instant.parse("2100-01-01T12:00:00Z");
        futura.status = "PENDING";
        semear(s, futura);

        exigeAchados(buscar(api, s, "minAmount", "10", "maxAmount", "10.0000"), "10 a 10", List.of("10.00"));
        exigeAchados(buscar(api, s, "minAmount", "9", "maxAmount", "10"), "9 a 10", List.of("9.00", "10.00"));
        exigeAchados(buscar(api, s, "minAmount", "10.0001", "maxAmount", "999999999999.9999"), "acima de 10",
                List.of("10.01", "100.00", "futura"));
        exigeAchados(buscar(api, s, "from", "0001-01-01", "to", "9999-12-31"), "todas as datas",
                List.of("9.00", "10.00", "10.01", "100.00", "futura"));
        exigeAchados(buscar(api, s), "sem filtro", List.of("9.00", "10.00", "10.01", "100.00", "futura"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "%|100% algodao",
        "_|a_b",
        "a_b|a_b",
        "\\|caminho c:\\pasta",
        "'|copo d'agua",
        "ALGODAO|100% algodao",
        "ITEM|so-estabelecimento;so-nota",
        "'; drop table transactions; --|",
        "xyzz|",
        "xy zz|",
        "\" a_b\"|",
        "\"   \"|100% algodao;a_b;axb;caminho c:\\pasta;copo d'agua;so-estabelecimento;so-nota;fim-xy"})
    void deve_procurar_o_trecho_literal_em_descricao_estabelecimento_e_nota(String q, String esperadas, ApiClient api) {
        // prova: q é texto, em três campos, sem olhar a caixa · mata: like sem escape; busca em um campo só; campos
        // concatenados (nulo apaga a linha; o trecho atravessa dois); q aparado; toLowerCase no locale turco
        Sessao s = entrar(api);
        String conta = conta(api, s);
        for (String descricao : List.of("100% algodao", "a_b", "axb", "caminho c:\\pasta", "copo d'agua",
                "so-estabelecimento", "so-nota", "fim-xy")) {
            Linha l = new Linha(descricao, conta);
            if (descricao.equals("so-estabelecimento")) {
                l.estabelecimento = "Padaria Item Central";
            }
            if (descricao.equals("so-nota")) {
                l.nota = "linha um\ncom item perdido";
            }
            if (descricao.equals("fim-xy")) {
                l.estabelecimento = "zz-inicio";
            }
            semear(s, l);
        }

        // o validador do cliente dá o q só de espaços como ausente e recusa o pedido, embora o parâmetro seja opcional
        ApiClient cliente = q.isBlank() ? ApiClient.semContrato(api.porta()) : api;

        exigeAchados(buscar(cliente, s, "q", q), q, esperadas == null ? List.of() : List.of(esperadas.split(";")));
    }

    @Test
    void deve_achar_o_texto_gravado_em_maiusculas_em_cada_um_dos_tres_campos(ApiClient api) {
        // prova: a caixa não conta, campo a campo · mata: strpos sem lower na descrição, no estabelecimento ou na nota
        Sessao s = entrar(api);
        String conta = conta(api, s);
        Linha naDescricao = new Linha("TESTE ALFA", conta);
        Linha noEstabelecimento = new Linha("segunda", conta);
        noEstabelecimento.estabelecimento = "TESTE BETA";
        Linha naNota = new Linha("terceira", conta);
        naNota.nota = "TESTE GAMA";
        for (Linha l : List.of(naDescricao, noEstabelecimento, naNota)) {
            semear(s, l);
        }

        exigeAchados(buscar(api, s, "q", "alfa"), "descrição", List.of("TESTE ALFA"));
        exigeAchados(buscar(api, s, "q", "beta"), "estabelecimento", List.of("segunda"));
        exigeAchados(buscar(api, s, "q", "gama"), "nota", List.of("terceira"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "|TESTE futura;Banana;DAMASCO;damasco;abacate;cenoura",
        "bookedAt,desc|TESTE futura;Banana;DAMASCO;damasco;abacate;cenoura",
        "bookedAt|cenoura;DAMASCO;damasco;abacate;Banana;TESTE futura",
        "amount,asc|Banana;DAMASCO;damasco;abacate;cenoura;TESTE futura",
        "amount,desc|TESTE futura;cenoura;DAMASCO;damasco;abacate;Banana",
        "description,asc|abacate;Banana;cenoura;DAMASCO;damasco;TESTE futura",
        "description,desc|TESTE futura;DAMASCO;damasco;cenoura;Banana;abacate"})
    void deve_ordenar_com_desempate_crescente_pelo_id_nas_duas_direcoes(String sort, String ordem, ApiClient api) {
        // prova: cada ordem, o padrão e o empate, também página a página · mata: sem desempate; desempate que segue a
        // direção; valor como texto; descrição sem lower; ordem padrão asc; página repetindo ou pulando linha
        Sessao s = entrar(api);
        String conta = conta(api, s);
        List<UUID> ids = Stream.generate(UUID::randomUUID).limit(6).sorted((x, y) -> x.toString()
                .compareTo(y.toString())).toList();
        // inseridas do maior id para o menor: a ordem do disco é o contrário da esperada no empate
        for (String[] dado : new String[][] {
            {"5", "TESTE futura", "500.00", "2026-04-01T12:00:00Z"},
            {"4", "cenoura", "100.00", "2026-01-01T12:00:00Z"},
            {"3", "abacate", "10.00", "2026-01-02T12:00:00Z"},
            {"2", "damasco", "10.00", "2026-01-02T12:00:00Z"},
            {"1", "DAMASCO", "10.00", "2026-01-02T12:00:00Z"},
            {"0", "Banana", "9.00", "2026-01-03T12:00:00Z"}}) {
            Linha l = new Linha(dado[1], conta);
            l.id = ids.get(Integer.parseInt(dado[0]));
            l.valor = dado[2];
            l.quando = Instant.parse(dado[3]);
            semear(s, l);
        }
        List<String> esperada = List.of(ordem.split(";"));
        String[] pedido = sort == null ? new String[0] : new String[] {"sort", sort};

        assertThat(descricoes(buscar(api, s, pedido))).containsExactlyElementsOf(esperada);
        for (int pagina = 0; pagina < 3; pagina++) {
            List<String> pares = new ArrayList<>(List.of(pedido));
            pares.addAll(List.of("size", "2", "page", String.valueOf(pagina)));
            Response r = buscar(api, s, pares.toArray(String[]::new));
            assertThat(descricoes(r)).as("página %s", pagina)
                    .containsExactlyElementsOf(esperada.subList(pagina * 2, pagina * 2 + 2));
            assertThat(total(r)).isEqualTo(6);
            assertThat(r.jsonPath().getInt("page.totalPages")).isEqualTo(3);
        }
        Response alem = buscar(api, s, "size", "2", "page", "9");
        assertThat(descricoes(alem)).isEmpty();
        assertThat(total(alem)).isEqualTo(6);
    }

    @Test
    void deve_mostrar_cada_item_como_o_get_por_id_o_mostra(ApiClient api) {
        // prova: a listagem tem a mesma forma, com version · mata: coluna trocada ou esquecida no SQL da listagem
        Sessao s = entrar(api);
        String conta = conta(api, s);
        String id = criado(api, s, ROTA, Map.of("accountId", conta,
                "amount", Map.of("amount", "12.34", "currency", "BRL"), "direction", "DEBIT",
                "bookedAt", "2026-01-10T12:00:00.123456Z", "description", "Teste Compra",
                "merchantName", "Teste Loja", "notes", "test-nota", "categoryId", ALIMENTACAO, "international", true));

        Response lista = buscar(api, s);
        Response uma = pedido(api, s).get(ROTA + "/" + id);

        assertThat(lista.statusCode()).as(lista.asString()).isEqualTo(200);
        assertThat(lista.jsonPath().getList("content")).containsExactly(uma.jsonPath().<Object>get("$"));
    }

    @Test
    void deve_responder_ao_id_alheio_ou_excluido_no_filtro_como_ao_inexistente(ApiClient api) {
        // prova: isolamento, item (e), e a regra 2 da fase · mata: SQL sem user_id; lista vazia para id alheio (que
        // difere do inexistente só se houver 400 num deles); 404; mensagem que revela que o id existe
        Sessao a = entrar(api);
        Sessao b = entrar(api);
        String contaDeA = conta(api, a);
        String categoriaDeA = categoria(api, a);
        Linha deA = new Linha("so-de-a", contaDeA);
        deA.categoria = categoriaDeA;
        semear(a, deA);
        String contaDeB = conta(api, b);
        String contaExcluida = conta(api, b);
        assertThat(excluir(api, b, CONTAS + "/" + contaExcluida).statusCode()).isEqualTo(204);
        String categoriaExcluida = categoria(api, b);
        assertThat(excluir(api, b, CATEGORIAS + "/" + categoriaExcluida).statusCode()).isEqualTo(204);

        exigeAchados(buscar(api, b), "B sem nada", List.of());
        for (var caso : Map.of("accountId", List.of(contaDeA, contaExcluida, UUID.randomUUID().toString()),
                "categoryId", List.of(categoriaDeA, categoriaExcluida, UUID.randomUUID().toString())).entrySet()) {
            java.util.Set<String> mensagens = new java.util.HashSet<>();
            for (String alvo : caso.getValue()) {
                Response r = buscar(api, b, caso.getKey(), alvo);
                ProblemaHttp.exige(r, 400, "validation", ROTA);
                assertThat(ProblemaHttp.campos(r)).containsExactly(caso.getKey());
                mensagens.add(r.jsonPath().getString("errors[0].message"));
            }
            assertThat(mensagens).as("mensagens de %s", caso.getKey()).hasSize(1);
        }
        exigeAchados(buscar(api, b, "accountId", contaDeB), "conta própria sem transação", List.of());
        exigeAchados(buscar(api, b, "categoryId", TRANSFERENCIA), "categoria do sistema sem uso", List.of());
        exigeAchados(buscar(api, a, "accountId", contaDeA), "a de A", List.of("so-de-a"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "q=test-marca%zz|request-rejected", "q=test-marca%FF|request-rejected",
        "q=test-marca%ED%A0%80|request-rejected", "from=test-marca%zz|request-rejected",
        "q=test-marca%00|validation"})
    void deve_recusar_a_consulta_ilegivel_sem_o_valor_no_corpo_nem_no_log(String consulta, String codigo,
            ApiClient api, CapturedOutput log) throws IOException {
        // prova: precedente da M-0016 nesta rota, e q=%00 no campo · mata: 500; filtro lido fora do caminho que o
        // ManipuladorDeProblemas cobre; q no log
        Sessao s = entrar(api);

        Response r = porSocket(api, s, consulta);

        ProblemaHttp.exige(r, 400, codigo, ROTA);
        if (codigo.equals("validation")) {
            assertThat(ProblemaHttp.campos(r)).containsExactly("q");
        }
        assertThat(r.asString()).doesNotContain("test-marca");
        assertThat(log.getAll()).doesNotContain("test-marca");
    }

    @Test
    void deve_deixar_o_texto_buscado_e_os_valores_fora_do_log(ApiClient api, CapturedOutput log) {
        // prova: q é dado da pessoa, na busca atendida e na recusada · mata: log do pedido ou da consulta
        Sessao s = entrar(api);

        exigeAchados(buscar(api, s, "q", "test-nome-reservado", "minAmount", "8765.4321"), "nada", List.of());
        assertThat(buscar(ApiClient.semContrato(api.porta()), s, "q", "test-nome-reservado", "size", "0")
                .statusCode()).isEqualTo(400);

        assertThat(log.getAll()).doesNotContain("test-nome-reservado", "8765.4321");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_aceitar_na_propria_rota_cada_exemplo_de_parametro_publicado(ApiClient api) {
        // prova: nenhum exemplo do contrato é recusado · mata: exemplo de sort, dia, valor ou enum fora do aceito;
        // exemplo de accountId ou categoryId, que é 400 para qualquer pessoa
        Map<String, Object> contrato = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        Map<String, Object> rota = (Map<String, Object>) ((Map<String, Object>) contrato.get("paths")).get(ROTA);
        assertThat(rota).as("api.yml sem %s", ROTA).containsKey("get");
        Sessao s = entrar(api);

        for (Map<String, Object> parametro : (List<Map<String, Object>>) ((Map<String, Object>) rota.get("get"))
                .get("parameters")) {
            Object exemplo = parametro.get("example");
            if (exemplo != null) {
                Response r = buscar(api, s, (String) parametro.get("name"), String.valueOf(exemplo));
                assertThat(r.statusCode()).as("%s=%s: %s", parametro.get("name"), exemplo, r.asString())
                        .isEqualTo(200);
            }
        }
    }

    /** O pedido como foi escrito: o cliente HTTP recodificaria o {@code %}. HTTP/1.0 para vir sem pedaços. */
    private static Response porSocket(ApiClient api, Sessao s, String consulta) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", api.porta())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + ROTA + "?" + consulta + " HTTP/1.0\r\nHost: localhost\r\n"
                    + "Authorization: Bearer " + s.access() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String[] partes = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                    .split("\r\n\r\n", 2);
            String[] linhas = partes[0].split("\r\n");
            ResponseBuilder resposta = new ResponseBuilder()
                    .setStatusCode(Integer.parseInt(linhas[0].split(" ")[1]))
                    .setBody(partes[1]);
            for (int i = 1; i < linhas.length; i++) {
                String[] cabecalho = linhas[i].split(":", 2);
                resposta.setHeader(cabecalho[0], cabecalho[1].strip());
                if (cabecalho[0].equalsIgnoreCase("Content-Type")) {
                    resposta.setContentType(cabecalho[1].strip());
                }
            }
            return resposta.build();
        }
    }
}
