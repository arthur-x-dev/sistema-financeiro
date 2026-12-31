package com.fintrack.contract;

import com.fintrack.integrations.ComAgregador;
import com.fintrack.integrations.Webhooks;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.security.PreparosDaMatriz;
import com.fintrack.security.PreparosDaMatriz.Recurso;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.BytesDeAnexo;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.TestClock;
import com.fintrack.testsupport.Repo;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0035: o exemplo de erro do {@code docs/artifacts/api.yml} é uma resposta que a rota DÁ. Para toda operação do
 * contrato, presente e futura: o par {@code field}/{@code message} de cada 400 sai da aplicação real quando aquele campo
 * do pedido de exemplo é estragado; e, nas rotas com parâmetro no caminho, pedir o {@code instance} do exemplo devolve o
 * status e o código dele. O 409 com o id genérico é a exceção, porque precisa de um recurso, e o instance é o dele: o de
 * versão ({@code If-Match}) sai do recurso da matriz; o de estado (M-0049), do preparo explícito da operação. O cliente
 * vai sem o filtro de contrato porque manda pedido inválido de propósito.
 */
@E2ETest
@Tag("contrato")
class ExemplosDeErroReaisE2E extends ComAgregador {

    private static final Set<String> METODOS = Set.of("get", "post", "put", "patch", "delete");
    /** Marca «tirar do pedido», diferente de mandar {@code null}. */
    private static final Object AUSENTE = new Object();
    /** O id que o {@code OpenApiConfig} põe no instance do exemplo quando a rota não declara um próprio. */
    private static final String ID_DE_EXEMPLO = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b";
    /** Versão bem formada que nenhum recurso recém-criado tem. */
    private static final String VERSAO_VELHA = "\"999999\"";

    /**
     * M-0049: o 409 que depende de estado, sem {@code If-Match}. Cada operação põe o seu recurso no estado que o provoca e
     * devolve o caminho dele. Sem linha aqui e sem id próprio no exemplo, a operação continua reprovando (404).
     */
    private final Map<String, BiFunction<ApiClient, String, String>> conflitosDeEstado = Map.of(
            "DELETE /api/v1/accounts/{id}", this::contaComTransacaoViva,
            "DELETE /api/v1/transactions/{id}", this::transacaoQueEstouraAoDesfazer);

    @Autowired
    JdbcTemplate jdbc;

    private final List<UUID> promovidos = new ArrayList<>();

    @AfterEach
    void limpar() {
        promovidos.forEach(id -> jdbc.update("update users set roles = array['USER']::text[] where id = ?", id));
    }

    private record Operacao(String metodo, String caminho, Map<String, Object> op) {
        @Override
        public String toString() {
            return metodo.toUpperCase(java.util.Locale.ROOT) + " " + caminho;
        }
    }

    /** O pedido de exemplo da operação, para estragar um pedaço dele por vez. */
    private record Pedido(String caminho, Map<String, Object> consulta, Map<String, Object> cabecalhos,
            Object corpo) {
    }

    @TestFactory
    Stream<DynamicTest> deve_devolver_o_campo_e_a_mensagem_do_exemplo_de_400_de_cada_operacao(ApiClient comContrato) {
        // prova: o exemplo é alcançável · mata: campo certo com mensagem de outra restrição; mensagem de e-mail em
        // campo que não é e-mail
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        List<Operacao> com400 = operacoes().stream().filter(o -> mapa(o.op().get("responses")).containsKey("400"))
                .toList();
        assertThat(com400).as("operações com 400 no contrato").isNotEmpty();
        return com400.stream().map(o -> DynamicTest.dynamicTest(o.toString(), () -> {
            if (ehWebhook(o)) {
                conferirWebhook(api, o, "400");
                return;
            }
            String token = token(api, o);
            Recurso recurso = recursoPrevio(api, o, token);
            for (Map<String, Object> exemplo : exemplos(o, "400")) {
                for (Object item : (List<?>) exemplo.get("errors")) {
                    assertAlcancavel(api, o, token, recurso, mapa(item));
                }
            }
        }));
    }

    @TestFactory
    Stream<DynamicTest> deve_responder_o_status_do_exemplo_quando_se_pede_o_instance_dele(ApiClient comContrato) {
        // prova: instance, status e código do exemplo combinam · mata: instance «/»; id válido no exemplo de id
        // inválido; finalidade obrigatória no exemplo de 404
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        List<Operacao> comParametro = operacoes().stream().filter(o -> o.caminho().contains("{")).toList();
        assertThat(comParametro).as("operações com parâmetro no caminho").isNotEmpty();
        assertThat(comParametro.stream().map(Operacao::toString)).as("preparo de 409 sem operação no contrato")
                .containsAll(conflitosDeEstado.keySet());
        return comParametro.stream().map(o -> DynamicTest.dynamicTest(o.toString(), () -> {
            if (ehWebhook(o)) {
                for (String status : mapa(o.op().get("responses")).keySet()) {
                    if (status.matches("4\\d\\d")) {
                        conferirWebhook(api, o, status);
                    }
                }
                return;
            }
            String token = token(api, o);
            List<String> errados = new ArrayList<>();
            for (String status : mapa(o.op().get("responses")).keySet()) {
                if (!status.matches("4\\d\\d")) {
                    continue;
                }
                for (Map<String, Object> exemplo : exemplos(o, status)) {
                    String instance = String.valueOf(exemplo.get("instance"));
                    Pedido tentativa;
                    if (conflitoDeVersao(o, status, instance)) {
                        tentativa = comVersaoVelha(api, o, token);
                        instance = tentativa.caminho();
                    } else if (conflitoDeEstado(o, status, instance)) {
                        // prova: o 409 publicado sai da rota · mata: exclusão que não recusa a conta em uso (204);
                        // estouro ao desfazer como 500; type ou status do exemplo que a rota não dá
                        instance = conflitosDeEstado.get(o.toString()).apply(api, token);
                        Pedido base = pedido(o, Recurso.NENHUM);
                        tentativa = new Pedido(instance, base.consulta(), base.cabecalhos(), base.corpo());
                    } else if (status.equals("413")) {
                        // M-0057: o tamanho recusa antes de achar a transação
                        Pedido base = pedido(o, Recurso.NENHUM);
                        tentativa = new Pedido(instance, base.consulta(), base.cabecalhos(),
                                BytesDeAnexo.pdfDe(10 * 1024 * 1024 + 1));
                    } else {
                        // sem o recurso prévio: o exemplo de erro fala de quem não tem nada
                        Pedido base = pedido(o, Recurso.NENHUM);
                        tentativa = new Pedido(instance, base.consulta(), base.cabecalhos(), base.corpo());
                    }
                    Response r = enviar(api, o, status.equals("401") ? null : token, tentativa);
                    String visto = r.statusCode() + " " + r.asString();
                    if (r.statusCode() != Integer.parseInt(status)
                            || !instance.equals(r.jsonPath().getString("instance"))
                            || !String.valueOf(exemplo.get("type")).equals(r.jsonPath().getString("type"))) {
                        errados.add(status + " em " + instance + " → " + visto);
                    }
                }
            }
            assertThat(errados).isEmpty();
        }));
    }

    @Autowired
    TestClock relogio;

    @Value("${FINTRACK_WEBHOOK_SECRET_SIMULADO}")
    String segredoDoWebhook;

    private static boolean ehWebhook(Operacao o) {
        return o.caminho().startsWith("/api/v1/webhooks/");
    }

    /**
     * M-0068: a rota não tem bearer nem campos: o que a faz recusar é a assinatura, o tamanho e a cota por IP. Cada
     * exemplo sai de um IP próprio, para o 429 não gastar a cota de mais ninguém.
     * prova: os exemplos publicados são respostas da rota · mata: exemplo de validation no 400; instance de um provedor
     * que daria 404
     */
    private void conferirWebhook(ApiClient api, Operacao o, String status) {
        for (Map<String, Object> exemplo : exemplos(o, status)) {
            String instance = String.valueOf(exemplo.get("instance"));
            byte[] corpo = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try (Webhooks provedor = new Webhooks(api.porta(), segredoDoWebhook)) {
                var r = switch (status) {
                    case "400" -> provedor.enviar(instance, corpo,
                            Webhooks.assinatura(segredoDoWebhook, relogio.instant(), corpo));
                    case "413" -> provedor.enviar(instance, new byte[256 * 1024 + 1]);
                    case "429" -> {
                        for (int i = 0; i < 60; i++) {
                            provedor.enviar(instance, corpo);
                        }
                        yield provedor.enviar(instance, corpo);
                    }
                    default -> provedor.enviar(instance, corpo);
                };
                assertThat(r.statusCode()).as("%s %s: %s", status, instance, r.body())
                        .isEqualTo(Integer.parseInt(status));
                assertThat(r.body()).contains("\"" + exemplo.get("type") + "\"", "\"" + instance + "\"");
            }
        }
    }

    /**
     * O 409 de uma rota com {@code If-Match} cujo exemplo usa o id genérico: ninguém o provoca sem um recurso, porque o id
     * que não existe é 404. Rota que declara um id próprio ({@code @ExemploDeCaminho}) é pedida no instance dela.
     */
    private static boolean conflitoDeVersao(Operacao o, String status, String instance) {
        return status.equals("409") && temIfMatch(o) && idGenerico(o, instance);
    }

    private boolean conflitoDeEstado(Operacao o, String status, String instance) {
        return status.equals("409") && !temIfMatch(o) && idGenerico(o, instance)
                && conflitosDeEstado.containsKey(o.toString());
    }

    private static boolean temIfMatch(Operacao o) {
        return parametros(o).stream().anyMatch(p -> "If-Match".equals(p.get("name")));
    }

    private static boolean idGenerico(Operacao o, String instance) {
        return instance.equals(o.caminho().replaceAll("\\{[^}]+}", ID_DE_EXEMPLO));
    }

    private String contaComTransacaoViva(ApiClient api, String token) {
        return "/api/v1/accounts/" + contaDe(lancamento(api, token));
    }

    /** O lançamento da matriz é um débito de 1.00: desfazê-lo soma sobre o saldo já no topo do NUMERIC(19,4). */
    private String transacaoQueEstouraAoDesfazer(ApiClient api, String token) {
        Recurso lancamento = lancamento(api, token);
        assertThat(jdbc.update("update accounts set balance = 999999999999999.00 where id = ?", contaDe(lancamento)))
                .isEqualTo(1);
        return lancamento.leitura();
    }

    private static Recurso lancamento(ApiClient api, String token) {
        return PreparosDaMatriz.de(linhaDe("delete", "/api/v1/transactions/{id}")).semente().criar(api, token);
    }

    private UUID contaDe(Recurso lancamento) {
        return jdbc.queryForObject("select account_id from transactions where id = cast(? as uuid)", UUID.class,
                lancamento.parametros().get("id"));
    }

    /**
     * O pedido de exemplo sobre o recurso prévio da matriz, com a versão velha.
     * prova: o 409 publicado é uma resposta da rota · mata: versão não conferida (200); conflito respondido como 404
     */
    private Pedido comVersaoVelha(ApiClient api, Operacao o, String token) {
        Recurso recurso = recursoPrevio(api, o, token);
        Pedido base = pedido(o, recurso);
        assertThat(base.caminho()).as("%s: sem o recurso prévio na matriz", o).doesNotContain(ID_DE_EXEMPLO)
                .isEqualTo(PreparosDaMatriz.caminho(linhaDe(o), recurso));
        Map<String, Object> cabecalhos = new LinkedHashMap<>(base.cabecalhos());
        cabecalhos.put("If-Match", VERSAO_VELHA);
        return new Pedido(base.caminho(), base.consulta(), cabecalhos, base.corpo());
    }

    // ---- estragar o pedido ------------------------------------------------------------------------------------

    private void assertAlcancavel(ApiClient api, Operacao o, String token, Recurso recurso,
            Map<String, Object> erro) {
        String campo = String.valueOf(erro.get("field"));
        List<Pedido> tentativas = tentativas(o, campo, recurso);
        assertThat(tentativas).as("%s: o campo %s não é do corpo nem parâmetro da operação", o, campo).isNotEmpty();
        List<String> vistos = new ArrayList<>();
        for (Pedido tentativa : tentativas) {
            Response r = enviar(api, o, token, tentativa);
            if (r.statusCode() == 400 && r.jsonPath().getList("errors") != null
                    && r.jsonPath().getList("errors").contains(erro)) {
                return;
            }
            vistos.add(r.statusCode() + " " + r.jsonPath().getString("errors"));
        }
        assertThat(vistos).as("%s: nenhuma forma de estragar «%s» devolve %s", o, campo, erro).contains("o exemplo");
    }

    private List<Pedido> tentativas(Operacao o, String campo, Recurso recurso) {
        Pedido base = pedido(o, recurso);
        List<Pedido> tentativas = new ArrayList<>();
        for (Map<String, Object> p : parametros(o)) {
            if (!campo.equals(p.get("name"))) {
                continue;
            }
            for (Object valor : List.of(AUSENTE, "x", "-1", "101", "x".repeat(300))) {
                Map<String, Object> consulta = new LinkedHashMap<>(base.consulta());
                Map<String, Object> cabecalhos = new LinkedHashMap<>(base.cabecalhos());
                String caminho = base.caminho();
                switch (String.valueOf(p.get("in"))) {
                    // só o parâmetro estragado muda: os outros do caminho ficam com o valor do recurso prévio
                    case "path" -> caminho = comOutroValor(o.caminho(), caminho, campo,
                            valor == AUSENTE ? "x" : String.valueOf(valor));
                    case "query" -> trocar(consulta, campo, valor);
                    default -> trocar(cabecalhos, campo, valor);
                }
                tentativas.add(new Pedido(caminho, consulta, cabecalhos, base.corpo()));
            }
        }
        if (base.corpo() instanceof byte[] && campo.equals("file")) {
            for (byte[] valor : new byte[][] {null, new byte[0], BytesDeAnexo.texto("<svg/>")}) {
                tentativas.add(new Pedido(base.caminho(), base.consulta(), base.cabecalhos(), valor));
            }
        } else if (base.corpo() != null && !(base.corpo() instanceof byte[])) {
            Map<String, Object> corpo = mapa(base.corpo());
            if (campo.equals("body")) {
                tentativas.add(new Pedido(base.caminho(), base.consulta(), base.cabecalhos(), Map.of()));
                tentativas.add(new Pedido(base.caminho(), base.consulta(), base.cabecalhos(), "{"));
            } else if (propriedades(o).contains(campo)) {
                java.util.Arrays.asList(AUSENTE, null, "", "x", 1, "x".repeat(300), List.of()).forEach(valor -> {
                    Map<String, Object> mudado = new LinkedHashMap<>(corpo);
                    trocar(mudado, campo, valor);
                    tentativas.add(new Pedido(base.caminho(), base.consulta(), base.cabecalhos(), mudado));
                });
            }
        }
        return tentativas;
    }

    private static void trocar(Map<String, Object> mapa, String chave, Object valor) {
        if (valor == AUSENTE) {
            mapa.remove(chave);
        } else {
            mapa.put(chave, valor);
        }
    }

    /** M-0046: o mesmo recurso prévio da matriz, criado pelo dono do token; rota pública não tem. */
    private static Recurso recursoPrevio(ApiClient api, Operacao o, String token) {
        MatrizDeAutorizacao.Linha linha = linhaDe(o);
        return linha == null || linha.nivel() == Nivel.PUBLICO ? Recurso.NENHUM
                : PreparosDaMatriz.de(linha).semente().criar(api, token);
    }

    private static MatrizDeAutorizacao.Linha linhaDe(Operacao o) {
        return linhaDe(o.metodo(), o.caminho());
    }

    private static MatrizDeAutorizacao.Linha linhaDe(String metodo, String caminho) {
        return MatrizDeAutorizacao.LINHAS.stream()
                .filter(l -> l.metodo().equalsIgnoreCase(metodo) && l.caminho().equals(caminho))
                .findFirst().orElse(null);
    }

    private Pedido pedido(Operacao o, Recurso recurso) {
        Map<String, Object> consulta = new LinkedHashMap<>();
        Map<String, Object> cabecalhos = new LinkedHashMap<>();
        String caminho = o.caminho();
        for (Map<String, Object> p : parametros(o)) {
            String nome = String.valueOf(p.get("name"));
            Map<String, Object> esquema = mapa(p.get("schema"));
            if ("path".equals(p.get("in"))) {
                String valor = recurso.parametros().containsKey(nome) ? recurso.parametros().get(nome)
                        : esquema.get("enum") instanceof List<?> l ? String.valueOf(l.getFirst())
                        : UUID.randomUUID().toString();
                caminho = concreto(caminho, nome, valor);
            } else if ("header".equals(p.get("in"))) {
                // sem recurso prévio, a ETag de uma conta recém-criada
                cabecalhos.put(nome, recurso.cabecalhos().getOrDefault(nome, "\"0\""));
            }
        }
        Object corpo = null;
        if (ehUpload(o)) {
            corpo = BytesDeAnexo.pdf();
        } else if (o.op().get("requestBody") != null) {
            Map<String, Object> midia = mapa(mapa(mapa(o.op().get("requestBody")).get("content"))
                    .get("application/json"));
            corpo = mapa(mapa(midia.get("examples")).values().iterator().next()).get("value");
        }
        return new Pedido(caminho, consulta, cabecalhos, corpo);
    }

    /** M-0057: o único corpo que não é JSON. */
    private static boolean ehUpload(Operacao o) {
        return o.op().get("requestBody") != null
                && mapa(mapa(o.op().get("requestBody")).get("content")).containsKey("multipart/form-data");
    }

    private static String concreto(String caminho, String nome, String valor) {
        return caminho.replace("{" + nome + "}", valor);
    }

    /** Troca, no caminho já preenchido, o segmento que o molde reserva ao parâmetro. */
    private static String comOutroValor(String molde, String preenchido, String nome, String valor) {
        String[] partes = preenchido.split("/");
        int posicao = List.of(molde.split("/")).indexOf("{" + nome + "}");
        assertThat(posicao).as("%s no caminho %s", nome, molde).isNotNegative();
        partes[posicao] = valor;
        return String.join("/", partes);
    }

    private static Response enviar(ApiClient api, Operacao o, String token, Pedido pedido) {
        RequestSpecification r = api.requisicao().urlEncodingEnabled(true).queryParams(pedido.consulta())
                .headers(pedido.cabecalhos());
        if (token != null) {
            r = r.header("Authorization", "Bearer " + token);
        }
        if (pedido.corpo() instanceof byte[] arquivo) {
            r = r.multiPart("file", "teste.pdf", arquivo, "application/pdf");
        } else if (pedido.corpo() != null) {
            r = r.contentType("application/json").body(pedido.corpo() instanceof Map<?, ?> m
                    ? Cadastros.json(mapa(m)) : String.valueOf(pedido.corpo()));
        }
        return r.request(o.metodo().toUpperCase(java.util.Locale.ROOT), pedido.caminho());
    }

    /** Uma conta nova por operação, para o limite de tentativas e o estado de uma não contaminarem a outra. */
    private String token(ApiClient api, Operacao o) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        boolean admin = MatrizDeAutorizacao.LINHAS.stream().anyMatch(l -> l.nivel() == Nivel.ADMIN
                && l.metodo().equalsIgnoreCase(o.metodo()) && l.caminho().equals(o.caminho()));
        if (admin) {
            UUID id = UUID.fromString(c.jsonPath().getString("id"));
            promovidos.add(id);
            jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = ?", id);
        }
        return r.jsonPath().getString("accessToken");
    }

    // ---- leitura do contrato ----------------------------------------------------------------------------------

    /** Dia e instante como texto: o exemplo vira corpo de pedido, e um {@code Date} mandaria um instante no dia. */
    private static Map<String, Object> contrato() {
        return OpenApiSnapshotIT.lerYaml(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
    }

    private static List<Operacao> operacoes() {
        List<Operacao> todas = new ArrayList<>();
        mapa(contrato().get("paths")).forEach((caminho, item) -> mapa(item).forEach((metodo, op) -> {
            if (METODOS.contains(metodo)) {
                todas.add(new Operacao(metodo, caminho, mapa(op)));
            }
        }));
        return todas;
    }

    private static List<Map<String, Object>> parametros(Operacao o) {
        return o.op().get("parameters") instanceof List<?> l
                ? l.stream().map(ExemplosDeErroReaisE2E::mapa).toList() : List.of();
    }

    private static Set<String> propriedades(Operacao o) {
        Map<String, Object> midia = mapa(mapa(mapa(o.op().get("requestBody")).get("content")).get("application/json"));
        String ref = String.valueOf(mapa(midia.get("schema")).get("$ref"));
        return mapa(mapa(mapa(mapa(contrato().get("components")).get("schemas"))
                .get(ref.substring(ref.lastIndexOf('/') + 1))).get("properties")).keySet();
    }

    private static List<Map<String, Object>> exemplos(Operacao o, String status) {
        Map<String, Object> midia = mapa(mapa(mapa(mapa(o.op().get("responses")).get(status)).get("content"))
                .get("application/problem+json"));
        return mapa(midia.get("examples")).values().stream().map(e -> mapa(mapa(e).get("value"))).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        assertThat(o).isInstanceOf(Map.class);
        return (Map<String, Object>) o;
    }
}
