package com.fintrack.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao;
import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.testsupport.IntegrationTest;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/**
 * ADR-0002 B7 e ADR-0004 seção 4: o contrato é COMPLETO, não só igual ao snapshot ({@code OpenApiSnapshotIT} cobre isso).
 * Toda operação tem exemplo de pedido, de sucesso e de cada erro; documenta os erros que a lógica dela produz (400 se tem
 * corpo ou parâmetro, 401 se não é {@code PUBLICO} na matriz, 403 se é {@code ADMIN}, 404 se tem id na rota); e todo erro
 * usa UM esquema só, em {@code application/problem+json}, com {@code type} por {@code pattern} e sem {@code enum} (código
 * novo pela regra C5 não pode virar quebra no oasdiff). O teste varre o documento inteiro: rota nova da Fase 1 em
 * diante é cobrada sem editar este arquivo. Lê o documento que a aplicação gera, o mesmo do snapshot.
 */
@IntegrationTest
@Tag("contrato")
class OpenApiCompletudeIT {

    private static final String PADRAO_DO_TYPE = "^urn:fintrack:problem:[a-z]+(-[a-z]+)*$";
    private static final Set<String> METODOS = Set.of("get", "post", "put", "patch", "delete");
    private static final String CADASTRO = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    /** Públicas cuja própria lógica responde 401 (ADR-0004 seção 4: «os erros da lógica dela»). */
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final Set<String> PUBLICAS_COM_401 = Set.of("post " + LOGIN, "post " + REFRESH,
            // M-0068: assinatura recusada
            "post /api/v1/webhooks/{provider}");

    @Value("${local.server.port}")
    int porta;

    @Value("${fintrack.consent.policy-version}")
    String versaoDaPolitica;

    private Map<String, Object> documento() throws IOException, InterruptedException {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/v3/api-docs")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        return mapa(new Yaml().load(r.body()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        assertThat(o).isInstanceOf(Map.class);
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> lista(Object o) {
        assertThat(o).isInstanceOf(List.class);
        return (List<Object>) o;
    }

    /** Segue {@code $ref} para {@code components.schemas}. */
    private static Map<String, Object> resolver(Map<String, Object> doc, Object no) {
        Map<String, Object> m = mapa(no);
        Object ref = m.get("$ref");
        if (ref == null) {
            return m;
        }
        String texto = String.valueOf(ref);
        assertThat(texto).startsWith("#/components/schemas/");
        return mapa(mapa(mapa(doc.get("components")).get("schemas")).get(texto.substring("#/components/schemas/".length())));
    }

    private record Operacao(String metodo, String caminho, Map<String, Object> corpo) {
        Map<String, Object> respostas() {
            return mapa(corpo.get("responses"));
        }

        @Override
        public String toString() {
            return metodo.toUpperCase(Locale.ROOT) + " " + caminho;
        }
    }

    private static List<Operacao> operacoes(Map<String, Object> doc) {
        List<Operacao> todas = new ArrayList<>();
        Map<String, Object> paths = mapa(doc.get("paths"));
        paths.forEach((caminho, item) -> mapa(item).forEach((metodo, op) -> {
            if (METODOS.contains(metodo)) {
                todas.add(new Operacao(metodo, caminho, mapa(op)));
            }
        }));
        return todas;
    }

    private static List<Operacao> deProduto(Map<String, Object> doc) {
        return operacoes(doc).stream().filter(o -> o.caminho().startsWith("/api/")).toList();
    }

    /** Os exemplos de uma mídia: {@code example} e/ou {@code examples.*.value}. */
    private static List<Object> exemplos(Map<String, Object> midia) {
        List<Object> achados = new ArrayList<>();
        if (midia.containsKey("example")) {
            achados.add(midia.get("example"));
        }
        if (midia.get("examples") instanceof Map<?, ?> nomeados) {
            nomeados.values().forEach(e -> achados.add(mapa(e).get("value")));
        }
        return achados;
    }

    @Test
    void deve_documentar_o_cadastro_como_post_com_as_respostas_da_logica_dele_e_so_elas() throws Exception {
        // dado
        Map<String, Object> doc = documento();

        // então: 201 + 400 (corpo), 403 (cadastro fechado), 409 (e-mail repetido); 401 não (é PUBLICO); 404 não (sem id);
        // 405, 406, 413, 415 e 5xx são do protocolo e não se repetem por operação (ADR-0004 seção 4)
        Operacao cadastro = deProduto(doc).stream()
                .filter(o -> o.caminho().equals(CADASTRO) && o.metodo().equals("post")).findFirst()
                .orElseThrow(() -> new AssertionError("POST " + CADASTRO + " não está no contrato"));
        assertThat(cadastro.respostas().keySet()).contains("201", "400", "403", "409")
                .doesNotContain("401", "404", "405", "406", "413", "415", "500", "default");
        assertThat(mapa(mapa(doc.get("paths")).get(CADASTRO)).keySet()).containsExactly("post");
    }

    @Test
    void deve_usar_um_unico_esquema_de_erro_em_problem_json_em_toda_resposta_de_erro_de_toda_operacao() throws Exception {
        // dado
        Map<String, Object> doc = documento();
        Set<String> esquemas = new TreeSet<>();

        // quando
        List<Operacao> operacoes = deProduto(doc);
        assertThat(operacoes).as("rotas de produto no contrato").isNotEmpty();
        for (Operacao op : operacoes) {
            op.respostas().forEach((status, resposta) -> {
                if (status.matches("[45]\\d\\d")) {
                    Map<String, Object> conteudo = mapa(mapa(resposta).get("content"));
                    assertThat(conteudo.keySet()).as("%s %s", op, status).containsExactly("application/problem+json");
                    Object ref = mapa(mapa(conteudo.get("application/problem+json")).get("schema")).get("$ref");
                    assertThat(ref).as("%s %s usa o esquema do erro por referência", op, status).isNotNull();
                    esquemas.add(String.valueOf(ref));
                }
            });
        }

        // então
        assertThat(esquemas).as("o mesmo esquema de erro em todas as respostas ≥ 400").hasSize(1);
    }

    @Test
    void deve_descrever_o_type_por_pattern_sem_enum_e_o_corpo_do_problem_detail_quando_o_esquema_de_erro_e_lido()
            throws Exception {
        // dado
        Map<String, Object> doc = documento();
        Operacao cadastro = deProduto(doc).stream().filter(o -> o.caminho().equals(CADASTRO)).findFirst().orElseThrow();
        Object ref = mapa(mapa(mapa(mapa(cadastro.respostas().get("409")).get("content"))
                .get("application/problem+json")).get("schema")).get("$ref");

        // quando
        Map<String, Object> esquema = resolver(doc, Map.of("$ref", ref));
        Map<String, Object> propriedades = mapa(esquema.get("properties"));

        // então: ADR-0004 seção 4 (pattern, nunca enum) e ADR-0001 seção 2 (os campos do ProblemDetail)
        assertThat(propriedades.keySet()).contains("type", "title", "status", "detail", "instance", "correlationId",
                "errors");
        Map<String, Object> type = mapa(propriedades.get("type"));
        assertThat(type.get("type")).isEqualTo("string");
        assertThat(type.get("pattern")).isEqualTo(PADRAO_DO_TYPE);
        assertThat(type).as("código novo pela regra C5 não pode virar quebra: nada de enum").doesNotContainKey("enum");
        Map<String, Object> errors = mapa(propriedades.get("errors"));
        assertThat(errors.get("type")).isEqualTo("array");
        assertThat(mapa(mapa(resolver(doc, errors.get("items")).get("properties"))).keySet())
                .containsExactlyInAnyOrder("field", "message");
        assertThat(Pattern.compile(PADRAO_DO_TYPE).matcher("urn:fintrack:problem:request-rejected").matches()).isTrue();
    }

    @Test
    void deve_trazer_exemplo_de_pedido_de_sucesso_e_de_cada_erro_em_toda_operacao_de_produto() throws Exception {
        // dado
        Map<String, Object> doc = documento();
        assertThat(deProduto(doc)).as("rotas de produto no contrato (sem elas o laço abaixo passaria vazio)").isNotEmpty();

        for (Operacao op : deProduto(doc)) {
            // pedido
            if (op.corpo().containsKey("requestBody")) {
                Map<String, Object> corpo = mapa(op.corpo().get("requestBody"));
                mapa(corpo.get("content")).forEach((tipo, midia) ->
                        assertThat(exemplos(mapa(midia))).as("exemplo do pedido de %s (%s)", op, tipo).isNotEmpty());
            }
            // sucesso e erros
            op.respostas().forEach((status, resposta) -> {
                Map<String, Object> r = mapa(resposta);
                if (!r.containsKey("content")) {
                    return;
                }
                mapa(r.get("content")).forEach((tipo, midia) -> {
                    List<Object> achados = exemplos(mapa(midia));
                    assertThat(achados).as("exemplo da resposta %s de %s (%s)", status, op, tipo).isNotEmpty();
                    if (status.matches("[45]\\d\\d")) {
                        for (Object exemplo : achados) {
                            Map<String, Object> problema = mapa(exemplo);
                            assertThat(String.valueOf(problema.get("type"))).as("type do exemplo %s de %s", status, op)
                                    .matches(PADRAO_DO_TYPE);
                            assertThat(String.valueOf(problema.get("status"))).isEqualTo(status);
                            if (String.valueOf(problema.get("type")).endsWith(":validation")) {
                                assertThat(lista(problema.get("errors"))).as("exemplo de validation traz errors[]").isNotEmpty();
                            }
                        }
                    }
                });
            });
        }
    }

    @Test
    void deve_documentar_so_os_erros_que_a_logica_de_cada_operacao_produz_quando_cruza_a_matriz() throws Exception {
        // dado
        Map<String, Object> doc = documento();
        assertThat(deProduto(doc)).as("rotas de produto no contrato (sem elas o laço abaixo passaria vazio)").isNotEmpty();

        for (Operacao op : deProduto(doc)) {
            Linha linha = MatrizDeAutorizacao.LINHAS.stream()
                    .filter(l -> l.metodo().equalsIgnoreCase(op.metodo()) && l.caminho().equals(op.caminho()))
                    .findFirst().orElseThrow(() -> new AssertionError(op + " não tem linha na matriz de autorização"));
            Set<String> status = op.respostas().keySet();
            boolean temEntrada = op.corpo().containsKey("requestBody")
                    || (op.corpo().get("parameters") instanceof List<?> p && !p.isEmpty());
            if (temEntrada) {
                assertThat(status).as("%s tem corpo ou parâmetro: 400 validation", op).contains("400");
            }
            if (PUBLICAS_COM_401.contains(op.metodo() + " " + op.caminho())) {
                assertThat(status).as("%s recusa credencial: 401", op).contains("401");
            } else if (linha.nivel() == Nivel.PUBLICO) {
                assertThat(status).as("%s é pública: sem 401", op).doesNotContain("401");
            } else {
                assertThat(status).as("%s é protegida: 401", op).contains("401");
            }
            if (linha.nivel() == Nivel.ADMIN) {
                assertThat(status).as("%s exige ADMIN: 403", op).contains("403");
            }
            if (op.caminho().contains("{")) {
                assertThat(status).as("%s tem id na rota: 404", op).contains("404");
            }
            assertThat(status).as("%s: erro de protocolo não se repete por operação", op)
                    .doesNotContain("405", "406", "415", "default");
        }
    }

    @Test
    void deve_descrever_o_pedido_e_a_resposta_do_cadastro_sem_segredo_e_com_os_limites_da_validacao() throws Exception {
        // dado
        Map<String, Object> doc = documento();
        Operacao cadastro = deProduto(doc).stream()
                .filter(o -> o.caminho().equals(CADASTRO) && o.metodo().equals("post")).findFirst().orElseThrow();

        // quando
        Map<String, Object> pedido = resolver(doc, mapa(mapa(mapa(cadastro.corpo().get("requestBody")).get("content"))
                .get("application/json")).get("schema"));
        Map<String, Object> sucesso = resolver(doc, mapa(mapa(mapa(cadastro.respostas().get("201")).get("content"))
                .get("application/json")).get("schema"));
        Map<String, Object> pp = mapa(pedido.get("properties"));

        // então: o pedido (limites iguais aos da validação em runtime)
        assertThat(pp.keySet()).containsExactlyInAnyOrder("email", "password", "displayName", "consents");
        assertThat(lista(pedido.get("required"))).containsExactlyInAnyOrder("email", "password", "displayName", "consents");
        assertThat(mapa(pp.get("password"))).containsEntry("minLength", 12).containsEntry("maxLength", 128);
        assertThat(mapa(pp.get("email"))).containsEntry("maxLength", 254).containsEntry("format", "email");
        assertThat(mapa(pp.get("displayName"))).containsEntry("maxLength", 100);
        assertThat(mapa(pp.get("consents")).get("type")).isEqualTo("array");

        // e a resposta: id, e-mail, nome e papéis; nenhum campo de senha, hash ou token
        assertThat(mapa(sucesso.get("properties")).keySet()).containsExactlyInAnyOrder("id", "email", "displayName",
                "roles");
        assertThat(cadastro.respostas().get("201")).isNotNull();
    }

    @Test
    void deve_documentar_o_login_com_200_400_e_401_sem_token_de_verdade_no_exemplo_quando_e_a_m_0007()
            throws Exception {
        // prova: o contrato do login e exemplo que o gitleaks libera · mata: rota sem 401; exemplo com cara de JWT
        Map<String, Object> doc = documento();
        Operacao login = deProduto(doc).stream()
                .filter(o -> o.caminho().equals(LOGIN) && o.metodo().equals("post")).findFirst()
                .orElseThrow(() -> new AssertionError("POST " + LOGIN + " não está no contrato"));

        assertThat(login.respostas().keySet()).contains("200", "400", "401")
                .doesNotContain("201", "403", "404", "405", "409", "500", "default");
        Map<String, Object> pedido = resolver(doc, mapa(mapa(mapa(login.corpo().get("requestBody")).get("content"))
                .get("application/json")).get("schema"));
        assertThat(mapa(pedido.get("properties")).keySet()).containsExactlyInAnyOrder("email", "password");
        assertThat(mapa(mapa(pedido.get("properties")).get("password"))).containsEntry("maxLength", 128);
        Map<String, Object> midia = mapa(mapa(mapa(login.respostas().get("200")).get("content"))
                .get("application/json"));
        Map<String, Object> sucesso = resolver(doc, midia.get("schema"));
        assertThat(mapa(sucesso.get("properties")).keySet())
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn");
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e ->
                assertThat(String.valueOf(mapa(e).get("accessToken"))).startsWith("exemplo"));
    }

    @Test
    void deve_documentar_o_429_com_retry_after_no_login_e_no_cadastro_quando_e_a_m_0010() throws Exception {
        // prova: o cliente sabe pelo contrato quanto esperar · mata: 429 fora do contrato; sem o cabeçalho
        Map<String, Object> doc = documento();
        for (String caminho : List.of(LOGIN, CADASTRO)) {
            Operacao op = deProduto(doc).stream()
                    .filter(o -> o.caminho().equals(caminho) && o.metodo().equals("post")).findFirst()
                    .orElseThrow(() -> new AssertionError("POST " + caminho + " não está no contrato"));
            assertThat(op.respostas().keySet()).as("%s", op).contains("429");
            Map<String, Object> resposta = mapa(op.respostas().get("429"));
            Map<String, Object> cabecalho = mapa(mapa(resposta.get("headers")).get("Retry-After"));
            assertThat(mapa(cabecalho.get("schema")).get("type")).as("%s Retry-After", op).isEqualTo("integer");
        }
    }

    @Test
    void deve_documentar_o_refresh_sem_corpo_nem_parametro_com_200_e_os_dois_401_quando_e_a_m_0008() throws Exception {
        // prova: o cliente sabe distinguir o reuso; o cookie vai sozinho pelo navegador · mata: cookie documentado como
        // parâmetro obrigatório; 401 sem o token-reused; corpo no pedido
        Map<String, Object> doc = documento();
        Operacao refresh = deProduto(doc).stream()
                .filter(o -> o.caminho().equals(REFRESH) && o.metodo().equals("post")).findFirst()
                .orElseThrow(() -> new AssertionError("POST " + REFRESH + " não está no contrato"));

        assertThat(refresh.respostas().keySet()).containsExactlyInAnyOrder("200", "401");
        assertThat(refresh.corpo()).doesNotContainKey("requestBody").doesNotContainKey("parameters");
        Map<String, Object> midia = mapa(mapa(mapa(refresh.respostas().get("200")).get("content"))
                .get("application/json"));
        assertThat(mapa(resolver(doc, midia.get("schema")).get("properties")).keySet())
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn");
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e ->
                assertThat(String.valueOf(mapa(e).get("accessToken"))).startsWith("exemplo"));
        Map<String, Object> recusa = mapa(mapa(mapa(refresh.respostas().get("401")).get("content"))
                .get("application/problem+json"));
        assertThat(exemplos(recusa)).extracting(e -> String.valueOf(mapa(e).get("type")))
                .containsExactlyInAnyOrder("urn:fintrack:problem:unauthenticated", "urn:fintrack:problem:token-reused");
    }

    @Test
    void deve_declarar_o_bearer_so_nas_operacoes_nao_publicas_da_matriz() throws Exception {
        // prova: o contrato diz quem exige token · mata: sem securitySchemes; security global (login exigiria token);
        // rota USER sem security
        Map<String, Object> doc = documento();
        Map<String, Object> esquema = mapa(mapa(mapa(doc.get("components")).get("securitySchemes")).get("bearer"));
        assertThat(esquema).containsEntry("type", "http").containsEntry("scheme", "bearer")
                .containsEntry("bearerFormat", "JWT");
        assertThat(doc).as("nada de security global").doesNotContainKey("security");

        for (Operacao op : deProduto(doc)) {
            Linha linha = MatrizDeAutorizacao.LINHAS.stream()
                    .filter(l -> l.metodo().equalsIgnoreCase(op.metodo()) && l.caminho().equals(op.caminho()))
                    .findFirst().orElseThrow(() -> new AssertionError(op + " sem linha na matriz"));
            if (linha.nivel() == Nivel.PUBLICO) {
                assertThat(op.corpo()).as("%s é pública", op).doesNotContainKey("security");
            } else {
                assertThat(op.corpo().get("security")).as("%s exige bearer", op)
                        .isEqualTo(List.of(Map.of("bearer", List.of())));
            }
        }
    }

    @Test
    void deve_documentar_o_proprio_usuario_com_200_e_401_e_sem_parametro_quando_e_a_m_0029() throws Exception {
        // prova: só os seis campos, sem pedido · mata: Principal virando parâmetro; hash, status ou versão no esquema
        Map<String, Object> doc = documento();
        Operacao me = deProduto(doc).stream()
                .filter(o -> o.caminho().equals("/api/v1/users/me") && o.metodo().equals("get")).findFirst()
                .orElseThrow(() -> new AssertionError("GET /api/v1/users/me não está no contrato"));

        assertThat(me.respostas().keySet()).containsExactlyInAnyOrder("200", "401");
        assertThat(me.corpo()).doesNotContainKey("requestBody").doesNotContainKey("parameters");
        Map<String, Object> midia = mapa(mapa(mapa(me.respostas().get("200")).get("content")).get("application/json"));
        assertThat(mapa(resolver(doc, midia.get("schema")).get("properties")).keySet())
                .containsExactlyInAnyOrder("id", "email", "displayName", "roles", "locale", "timezone");
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e ->
                assertThat(String.valueOf(mapa(e).get("email"))).endsWith("@exemplo.com"));
    }

    @Test
    void deve_documentar_o_pedido_e_a_redefinicao_de_senha_quando_e_a_m_0011() throws Exception {
        // prova: 202 sem corpo, limite com Retry-After, 204 e os limites da senha · mata: corpo no 202; 429 ausente;
        // política diferente da do cadastro; 401, 404 ou 409 que a rota não produz
        Map<String, Object> doc = documento();
        Map<String, Operacao> porCaminho = new java.util.HashMap<>();
        deProduto(doc).forEach(o -> porCaminho.put(o.caminho(), o));
        Operacao pedido = porCaminho.get("/api/v1/auth/password/forgot");
        Operacao redefinicao = porCaminho.get("/api/v1/auth/password/reset");
        assertThat(pedido).as("POST .../password/forgot no contrato").isNotNull();
        assertThat(redefinicao).as("POST .../password/reset no contrato").isNotNull();

        assertThat(pedido.respostas().keySet()).containsExactlyInAnyOrder("202", "400", "429");
        assertThat(mapa(pedido.respostas().get("202"))).doesNotContainKey("content");
        assertThat(mapa(mapa(pedido.respostas().get("429")).get("headers"))).containsKey("Retry-After");
        assertThat(redefinicao.respostas().keySet()).containsExactlyInAnyOrder("204", "400");
        assertThat(mapa(redefinicao.respostas().get("204"))).doesNotContainKey("content");
        Map<String, Object> corpo = resolver(doc, mapa(mapa(mapa(redefinicao.corpo().get("requestBody"))
                .get("content")).get("application/json")).get("schema"));
        assertThat(mapa(corpo.get("properties")).keySet()).containsExactlyInAnyOrder("token", "password");
        assertThat(lista(corpo.get("required"))).containsExactlyInAnyOrder("token", "password");
        assertThat(mapa(mapa(corpo.get("properties")).get("password"))).containsEntry("minLength", 12)
                .containsEntry("maxLength", 128);
        assertThat(mapa(mapa(corpo.get("properties")).get("token"))).containsEntry("maxLength", 128);
    }

    @Test
    void deve_documentar_o_logout_sem_corpo_nem_parametro_com_204_401_e_503_quando_e_a_m_0009() throws Exception {
        // prova: o cliente sabe que o 503 quer dizer «não saiu» · mata: cookie documentado como parâmetro; corpo no 204;
        // rota sem o 503
        Map<String, Object> doc = documento();
        Operacao logout = deProduto(doc).stream()
                .filter(o -> o.caminho().equals("/api/v1/auth/logout") && o.metodo().equals("post")).findFirst()
                .orElseThrow(() -> new AssertionError("POST /api/v1/auth/logout não está no contrato"));

        assertThat(logout.respostas().keySet()).containsExactlyInAnyOrder("204", "401", "503");
        assertThat(logout.corpo()).doesNotContainKey("requestBody").doesNotContainKey("parameters");
        assertThat(mapa(logout.respostas().get("204"))).doesNotContainKey("content");
        assertThat(exemplos(mapa(mapa(mapa(logout.respostas().get("503")).get("content"))
                .get("application/problem+json")))).extracting(e -> String.valueOf(mapa(e).get("type")))
                        .containsExactly("urn:fintrack:problem:provider-unavailable");
    }

    @Test
    void deve_documentar_a_edicao_condicional_e_a_troca_de_senha() throws Exception {
        // prova (M-0012): o front gera o cliente disto · mata: sem 409, sem 429, sem If-Match, sem ETag, sem bearer
        Map<String, Object> doc = documento();
        Map<String, Object> eu = mapa(mapa(doc.get("paths")).get("/api/v1/users/me"));
        Map<String, Object> editar = mapa(eu.get("patch"));
        Map<String, Object> senha = mapa(mapa(mapa(doc.get("paths")).get("/api/v1/users/me/password")).get("put"));

        assertThat(mapa(editar.get("responses")).keySet()).containsExactlyInAnyOrder("200", "400", "401", "409");
        assertThat(mapa(senha.get("responses")).keySet()).containsExactlyInAnyOrder("200", "400", "401", "429");
        assertThat(lista(editar.get("parameters")).stream().map(OpenApiCompletudeIT::mapa)
                .filter(x -> "If-Match".equals(x.get("name")))).singleElement()
                .satisfies(x -> assertThat(x.get("required")).isEqualTo(true));
        for (Map<String, Object> ok : List.of(mapa(mapa(mapa(eu.get("get")).get("responses")).get("200")),
                mapa(mapa(editar.get("responses")).get("200")))) {
            assertThat(mapa(ok.get("headers")).keySet()).contains("ETag");
        }
        assertThat(mapa(mapa(mapa(senha.get("responses")).get("429")).get("headers")).keySet()).contains("Retry-After");
        assertThat(editar.get("security")).isNotNull();
        assertThat(senha.get("security")).isNotNull();
    }

    @Test
    void deve_documentar_os_consentimentos_com_respostas_entradas_e_exemplos_que_a_rota_aceita() throws Exception {
        // prova (M-0013): o front gera o cliente disto · mata: sem 201, 404 ou 409; finalidade sem enum; exemplo que a
        // própria rota recusa; dado interno no esquema; cadastro anunciando BANK_SHARING
        Map<String, Object> doc = documento();
        Map<String, Object> paths = mapa(doc.get("paths"));
        Map<String, Object> colecao = mapa(paths.get("/api/v1/users/me/consents"));
        Map<String, Object> um = mapa(paths.get("/api/v1/users/me/consents/{purpose}"));
        assertThat(colecao.keySet()).containsExactlyInAnyOrder("get", "post");
        assertThat(um.keySet()).containsExactly("delete");
        Map<String, Object> listar = mapa(colecao.get("get"));
        Map<String, Object> conceder = mapa(colecao.get("post"));
        Map<String, Object> revogar = mapa(um.get("delete"));

        assertThat(mapa(listar.get("responses")).keySet()).containsExactlyInAnyOrder("200", "401");
        assertThat(listar).doesNotContainKey("parameters").doesNotContainKey("requestBody");
        assertThat(mapa(conceder.get("responses")).keySet())
                .containsExactlyInAnyOrder("200", "201", "400", "401", "409");
        assertThat(mapa(revogar.get("responses")).keySet())
                .containsExactlyInAnyOrder("204", "400", "401", "404", "409");
        assertThat(mapa(mapa(revogar.get("responses")).get("204"))).doesNotContainKey("content");
        for (Map<String, Object> op : List.of(listar, conceder, revogar)) {
            assertThat(op.get("security")).isEqualTo(List.of(Map.of("bearer", List.of())));
        }

        Map<String, Object> finalidade = lista(revogar.get("parameters")).stream().map(OpenApiCompletudeIT::mapa)
                .filter(p -> "purpose".equals(p.get("name"))).findFirst().orElseThrow();
        assertThat(finalidade).containsEntry("in", "path").containsEntry("required", true);
        assertThat(lista(mapa(finalidade.get("schema")).get("enum")))
                .containsExactly("TERMS", "DATA_PROCESSING", "BANK_SHARING");

        Map<String, Object> midia = mapa(mapa(mapa(conceder.get("requestBody")).get("content"))
                .get("application/json"));
        Map<String, Object> pedido = resolver(doc, midia.get("schema"));
        assertThat(mapa(pedido.get("properties")).keySet()).containsExactlyInAnyOrder("purpose", "policyVersion");
        assertThat(lista(pedido.get("required"))).containsExactlyInAnyOrder("purpose", "policyVersion");
        assertThat(lista(mapa(mapa(pedido.get("properties")).get("purpose")).get("enum")))
                .containsExactly("TERMS", "DATA_PROCESSING", "BANK_SHARING");
        assertThat(mapa(mapa(pedido.get("properties")).get("policyVersion"))).containsEntry("maxLength", 100);
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e -> {
            assertThat(mapa(e).keySet()).containsExactlyInAnyOrder("purpose", "policyVersion");
            assertThat(mapa(e).get("purpose")).isIn("TERMS", "DATA_PROCESSING", "BANK_SHARING");
            assertThat(mapa(e).get("policyVersion")).isEqualTo(versaoDaPolitica);
        });

        Map<String, Object> sucesso = resolver(doc, mapa(mapa(mapa(mapa(listar.get("responses")).get("200"))
                .get("content")).get("application/json")).get("schema"));
        assertThat(mapa(sucesso.get("properties")).keySet())
                .containsExactlyInAnyOrder("currentPolicyVersion", "consents");
        Map<String, Object> item = resolver(doc,
                mapa(mapa(sucesso.get("properties")).get("consents")).get("items"));
        assertThat(mapa(item.get("properties")).keySet()).containsExactlyInAnyOrder("purpose", "status", "mandatory",
                "policyVersion", "grantedAt", "revokedAt");
        assertThat(lista(item.get("required"))).containsExactlyInAnyOrder("purpose", "status", "mandatory");
        assertThat(lista(mapa(mapa(item.get("properties")).get("status")).get("enum")))
                .containsExactly("GRANTED", "REVOKED", "NOT_GRANTED");

        Map<String, Object> cadastro = resolver(doc, mapa(mapa(mapa(mapa(mapa(paths.get(CADASTRO)).get("post"))
                .get("requestBody")).get("content")).get("application/json")).get("schema"));
        assertThat(lista(mapa(mapa(mapa(cadastro.get("properties")).get("consents")).get("items")).get("enum")))
                .containsExactly("TERMS", "DATA_PROCESSING");
    }

    /** Todo texto do documento, com o caminho até ele. */
    private static void textos(Object no, String caminho, Map<String, String> achados) {
        if (no instanceof Map<?, ?> m) {
            m.forEach((chave, valor) -> textos(valor, caminho + "/" + chave, achados));
        } else if (no instanceof List<?> l) {
            for (int i = 0; i < l.size(); i++) {
                textos(l.get(i), caminho + "/" + i, achados);
            }
        } else if (no instanceof String s) {
            achados.put(caminho, s);
        }
    }

    @Test
    void deve_publicar_texto_e_nunca_chave_de_bundle_em_lugar_nenhum_do_documento() throws Exception {
        // prova (M-0012, emenda): cabeçalho, parâmetro e esquema também saem traduzidos · mata: description de @Header
        // com chave, que o springdoc não traduz; chave digitada errado em qualquer anotação
        Properties bundle = new Properties();
        try (Reader r = new InputStreamReader(
                getClass().getResourceAsStream("/messages.properties"), StandardCharsets.UTF_8)) {
            bundle.load(r);
        }
        Pattern formaDeChave = Pattern.compile("(openapi|validation|problem|email)(\\.[A-Za-z0-9_-]+)+");
        Map<String, String> achados = new LinkedHashMap<>();
        textos(documento(), "", achados);

        assertThat(achados).isNotEmpty();
        assertThat(achados.entrySet().stream()
                .filter(e -> bundle.containsKey(e.getValue()) || formaDeChave.matcher(e.getValue()).matches())
                .map(e -> e.getKey() + " = " + e.getValue())).isEmpty();
    }

    @Test
    void deve_publicar_o_exemplo_do_If_Match_na_forma_que_a_rota_aceita() throws Exception {
        // prova (M-0012, emenda): quem copia o exemplo não leva 400 · mata: exemplo sem as aspas; sem exemplo
        Map<String, Object> editar = mapa(mapa(mapa(documento().get("paths")).get("/api/v1/users/me")).get("patch"));
        Map<String, Object> ifMatch = lista(editar.get("parameters")).stream().map(OpenApiCompletudeIT::mapa)
                .filter(p -> "If-Match".equals(p.get("name"))).findFirst().orElseThrow();

        assertThat(exemplos(ifMatch)).isNotEmpty().allSatisfy(
                e -> assertThat(String.valueOf(e)).matches("\"(0|[1-9][0-9]{0,17})\""));
    }

    @Test
    void deve_documentar_a_exportacao_com_202_404_status_enumerado_e_exemplo_sem_hash() throws Exception {
        // prova (M-0014 e M-0034): o front gera o cliente disto · mata: 200 no POST; sem 404 ou 400; status sem enum;
        // pedido sem a senha, ou sem o 429; descrição que ainda diz «Sem corpo»; exemplo com hash
        Map<String, Object> doc = documento();
        Map<String, Object> paths = mapa(doc.get("paths"));
        Map<String, Object> pedir = mapa(mapa(paths.get("/api/v1/users/me/data-exports")).get("post"));
        Map<String, Object> ler = mapa(mapa(paths.get("/api/v1/users/me/data-exports/{id}")).get("get"));

        assertThat(mapa(pedir.get("responses")).keySet()).containsExactlyInAnyOrder("202", "400", "401", "429");
        assertThat(pedir).doesNotContainKey("parameters");
        assertThat(String.valueOf(pedir.get("description"))).doesNotContain("Sem corpo").contains("senha");
        assertThat(mapa(mapa(mapa(pedir.get("responses")).get("429")).get("headers"))).containsKey("Retry-After");
        Map<String, Object> corpo = mapa(pedir.get("requestBody"));
        assertThat(corpo).containsEntry("required", true);
        Map<String, Object> entrada = mapa(mapa(corpo.get("content")).get("application/json"));
        Map<String, Object> senha = resolver(doc, entrada.get("schema"));
        assertThat(mapa(senha.get("properties")).keySet()).containsExactly("currentPassword");
        assertThat(lista(senha.get("required"))).containsExactly("currentPassword");
        assertThat(mapa(mapa(senha.get("properties")).get("currentPassword")))
                .containsEntry("format", "password").containsEntry("minLength", 1).containsEntry("maxLength", 128);
        assertThat(exemplos(entrada)).isNotEmpty().allSatisfy(e ->
                assertThat(mapa(e).keySet()).containsExactly("currentPassword"));
        Map<String, Object> aceito = mapa(mapa(mapa(mapa(pedir.get("responses")).get("202")).get("content"))
                .get("application/json"));
        assertThat(mapa(resolver(doc, aceito.get("schema")).get("properties")).keySet())
                .containsExactlyInAnyOrder("id", "status", "requestedAt");
        assertThat(mapa(ler.get("responses")).keySet()).containsExactlyInAnyOrder("200", "400", "401", "404");
        for (Map<String, Object> op : List.of(pedir, ler)) {
            assertThat(op.get("security")).isEqualTo(List.of(Map.of("bearer", List.of())));
        }
        assertThat(lista(ler.get("parameters"))).singleElement().satisfies(p -> {
            assertThat(mapa(p)).containsEntry("name", "id").containsEntry("in", "path");
            assertThat(mapa(mapa(p).get("schema"))).containsEntry("format", "uuid");
        });
        Map<String, Object> midia = mapa(mapa(mapa(mapa(ler.get("responses")).get("200")).get("content"))
                .get("application/json"));
        Map<String, Object> esquema = resolver(doc, midia.get("schema"));
        assertThat(mapa(esquema.get("properties")).keySet())
                .containsExactlyInAnyOrder("id", "status", "requestedAt", "completedAt", "expiresAt", "data");
        assertThat(lista(mapa(mapa(esquema.get("properties")).get("status")).get("enum")))
                .containsExactly("PENDING", "READY", "FAILED");
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e ->
                assertThat(String.valueOf(e)).doesNotContain("password", "_hash"));
    }

    @Test
    void deve_documentar_a_exclusao_da_conta_com_202_400_401_409_e_429_quando_e_a_m_0015() throws Exception {
        // prova: o contrato da exclusão, com a senha no pedido · mata: rota sem corpo; 200 ou 204; sem 409 ou 429
        Map<String, Object> doc = documento();
        Operacao exclusao = deProduto(doc).stream()
                .filter(o -> o.caminho().equals("/api/v1/users/me") && o.metodo().equals("delete")).findFirst()
                .orElseThrow(() -> new AssertionError("DELETE /api/v1/users/me não está no contrato"));

        assertThat(exclusao.respostas().keySet()).containsExactlyInAnyOrder("202", "400", "401", "409", "429");
        assertThat(mapa(exclusao.respostas().get("202"))).doesNotContainKey("content");
        Map<String, Object> midia = mapa(mapa(mapa(exclusao.corpo().get("requestBody")).get("content"))
                .get("application/json"));
        Map<String, Object> esquema = resolver(doc, midia.get("schema"));
        assertThat(mapa(esquema.get("properties")).keySet()).containsExactly("currentPassword");
        assertThat(lista(esquema.get("required"))).containsExactly("currentPassword");
    }

    @Test
    void deve_documentar_a_listagem_administrativa_com_parametros_seis_campos_e_403_quando_e_a_m_0016()
            throws Exception {
        // prova: o contrato publica só os seis campos, os cinco parâmetros e um exemplo de erro que a rota produz ·
        // mata: hash ou version no item; parâmetro faltando ou Principal virando parâmetro; exemplo de 400 falando de
        // «email», que esta rota não tem
        Map<String, Object> doc = documento();
        Operacao lista = deProduto(doc).stream()
                .filter(o -> o.caminho().equals("/api/v1/admin/users") && o.metodo().equals("get")).findFirst()
                .orElseThrow(() -> new AssertionError("GET /api/v1/admin/users não está no contrato"));

        assertThat(lista.respostas().keySet()).containsExactlyInAnyOrder("200", "400", "401", "403");
        assertThat(lista.corpo()).doesNotContainKey("requestBody");
        assertThat(lista(lista.corpo().get("parameters"))).extracting(p -> String.valueOf(mapa(p).get("name")))
                .containsExactlyInAnyOrder("page", "size", "sort", "q", "status");
        assertThat(lista(lista.corpo().get("parameters"))).allSatisfy(p -> assertThat(mapa(p).get("required"))
                .isNotEqualTo(Boolean.TRUE));
        Map<String, Object> midia = mapa(mapa(mapa(lista.respostas().get("200")).get("content"))
                .get("application/json"));
        Map<String, Object> pagina = mapa(resolver(doc, midia.get("schema")).get("properties"));
        assertThat(pagina.keySet()).containsExactlyInAnyOrder("content", "page");
        Map<String, Object> item = resolver(doc, mapa(pagina.get("content")).get("items"));
        assertThat(mapa(item.get("properties")).keySet()).containsExactlyInAnyOrder("id", "email", "displayName",
                "roles", "status", "createdAt");
        assertThat(exemplos(midia)).isNotEmpty().allSatisfy(e -> assertThat(lista(mapa(e).get("content")))
                .isNotEmpty().allSatisfy(c -> assertThat(String.valueOf(mapa(c).get("email")))
                        .endsWith("@exemplo.com")));
        Map<String, Object> recusa = mapa(mapa(mapa(lista.respostas().get("400")).get("content"))
                .get("application/problem+json"));
        assertThat(exemplos(recusa)).isNotEmpty().allSatisfy(e -> assertThat(lista(mapa(e).get("errors")))
                .allSatisfy(erro -> assertThat(String.valueOf(mapa(erro).get("field")))
                        .isIn("page", "size", "sort", "q", "status")));
    }
}
