package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.BytesDeAnexo;
import com.fintrack.testsupport.Cadastros;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * O preparo de cada linha protegida da {@link MatrizDeAutorizacao} (ADR-0002 4.2): o que precisa existir antes, o pedido
 * válido mínimo e de quem é o que a rota toca. Rota nova é uma entrada aqui; o {@code MatrizDeAutorizacaoE2E} e o
 * {@code ExemplosDeErroReaisE2E} usam a mesma, e o {@code MatrizDeAutorizacaoTest} reprova a linha sem ela.
 */
public final class PreparosDaMatriz {

    /** O que a rota toca, e portanto o que se prova contra o usuário B. */
    public enum Posse {
        /** Só o que é do próprio token: não há o que cruzar. */
        PROPRIO,
        /** Um recurso com id, de um dono: item (d), B recebe 404 e o recurso não muda. */
        RECURSO_DE_DONO,
        /** Lista o que é do dono: item (e), o que A criou não aparece para B. */
        LISTAGEM_DE_DONO,
        /** Rota de administração: vê tudo por desenho; o papel é o item (c). */
        ADMINISTRACAO
    }

    /**
     * O que o dono criou antes do pedido.
     *
     * @param parametros os parâmetros de caminho da rota
     * @param cabecalhos a pré-condição (por exemplo, {@code If-Match})
     * @param leitura em {@link Posse#RECURSO_DE_DONO}, o GET em que o dono vê o recurso
     * @param marca em {@link Posse#LISTAGEM_DE_DONO}, o texto que só o que o dono criou tem
     */
    public record Recurso(Map<String, String> parametros, Map<String, String> cabecalhos, String leitura,
            String marca) {

        public static final Recurso NENHUM = new Recurso(Map.of(), Map.of(), null, null);
    }

    /** Cria, como o dono do token, o que a rota supõe existir. */
    @FunctionalInterface
    public interface Semente {
        Recurso criar(ApiClient api, String token);
    }

    public record Preparo(Posse posse, Semente semente, Map<String, Object> corpo) {
    }

    private static final Pattern PARAMETRO = Pattern.compile("\\{([^}]+)}");
    /** Ocupa o lugar do parâmetro quando o pedido é recusado antes de o valor importar (401 e 403). */
    private static final String ID_QUALQUER = "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b";

    private static final String EU = "/api/v1/users/me";
    private static final String CONSENTIMENTOS = EU + "/consents";
    private static final String EXPORTACOES = EU + "/data-exports";

    private static final String CATEGORIAS = "/api/v1/categories";

    private static final String REGRAS = "/api/v1/category-rules";
    /** «Mercado», do sistema: a regra da matriz não precisa criar categoria. */
    private static final Map<String, Object> REGRA = Map.of("matchField", "DESCRIPTION", "matchType", "CONTAINS",
            "pattern", "teste matriz", "categoryId", "01940000-0000-7000-8000-000000000002");

    private static final Map<String, Object> CONCESSAO = Map.of("purpose", "BANK_SHARING", "policyVersion", "v1");
    private static final Map<String, Object> SENHA_ATUAL = Map.of("currentPassword", Cadastros.SENHA);

    private static final String CONTAS = "/api/v1/accounts";
    private static final Map<String, Object> CONTA = Map.of("type", "CASH", "name", "Teste Matriz",
            "openingBalance", Map.of("amount", "1.00", "currency", "BRL"));

    private static final String TRANSACOES = "/api/v1/transactions";
    /** O valor entre chaves é trocado pelo parâmetro de mesmo nome que a semente criou. */
    private static final Map<String, Object> LANCAMENTO = Map.of("accountId", "{id}", "amount",
            Map.of("amount", "1.00", "currency", "BRL"), "direction", "DEBIT", "bookedAt", "2026-01-10T12:00:00Z",
            "description", "Teste Matriz");

    private static final Map<String, Object> TRANSFERENCIA = Map.of("fromAccountId", "{origem}", "toAccountId",
            "{destino}", "amount", Map.of("amount", "1.00", "currency", "BRL"), "bookedAt", "2026-01-10T12:00:00Z",
            "description", "Teste Matriz");
    private static final String ANEXOS = TRANSACOES + "/{id}/attachments";

    private static final String RECORRENCIAS = "/api/v1/recurrences";
    private static final String CONEXOES = "/api/v1/bank-connections";
    /** A primeira data é longe o bastante para o relógio da suíte não a alcançar, e dentro dos 5 anos. */
    private static final Map<String, Object> RECORRENCIA = Map.of("accountId", "{id}", "amount",
            Map.of("amount", "1.00", "currency", "BRL"), "direction", "DEBIT", "description", "Teste Matriz",
            "frequency", "MONTHLY", "startDate", "2028-01-10");

    static final Map<String, Preparo> PREPAROS = Map.ofEntries(
            Map.entry("GET " + EU, proprio(null)),
            Map.entry("POST /api/v1/auth/logout", proprio(null)),
            Map.entry("PATCH " + EU, new Preparo(Posse.PROPRIO, PreparosDaMatriz::etagDoPerfil,
                    Map.of("displayName", "Teste Matriz"))),
            Map.entry("PUT " + EU + "/password", proprio(Map.of("currentPassword", Cadastros.SENHA, "newPassword",
                    "test-senha-nova-da-matriz-123"))),
            Map.entry("DELETE " + EU, proprio(SENHA_ATUAL)),
            Map.entry("GET " + CONSENTIMENTOS,
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::consentimentoVigente, null)),
            Map.entry("POST " + CONSENTIMENTOS, proprio(CONCESSAO)),
            // a finalidade não é recurso de ninguém: revogar age sempre sobre o consentimento do próprio token
            Map.entry("DELETE " + CONSENTIMENTOS + "/{purpose}",
                    new Preparo(Posse.PROPRIO, PreparosDaMatriz::consentimentoVigente, null)),
            Map.entry("POST " + EXPORTACOES, proprio(SENHA_ATUAL)),
            Map.entry("GET " + EXPORTACOES + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::exportacaoPedida, null)),
            Map.entry("GET /api/v1/admin/users", new Preparo(Posse.ADMINISTRACAO, semNada(), null)),
            // M-0047
            Map.entry("GET /api/v1/institutions", proprio(null)),
            Map.entry("GET " + CONTAS, new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::contaCriada, null)),
            Map.entry("POST " + CONTAS, proprio(CONTA)),
            Map.entry("GET " + CONTAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::contaCriada, null)),
            Map.entry("PATCH " + CONTAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::contaComEtag, Map.of("name", "Teste Nova"))),
            Map.entry("DELETE " + CONTAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::contaCriada, null)),
            Map.entry("GET " + CATEGORIAS,
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::categoriaCriada, null)),
            Map.entry("POST " + CATEGORIAS, proprio(Map.of("name", "Teste Matriz", "kind", "EXPENSE"))),
            Map.entry("PATCH " + CATEGORIAS + "/{id}", new Preparo(Posse.RECURSO_DE_DONO,
                    PreparosDaMatriz::categoriaCriada, Map.of("name", "Teste Matriz Nova"))),
            Map.entry("DELETE " + CATEGORIAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::categoriaCriada, null)),
            // M-0049
            Map.entry("POST " + TRANSACOES, new Preparo(Posse.PROPRIO, PreparosDaMatriz::contaCriada, LANCAMENTO)),
            Map.entry("GET " + TRANSACOES + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::transacaoCriada, null)),
            Map.entry("PATCH " + TRANSACOES + "/{id}", new Preparo(Posse.RECURSO_DE_DONO,
                    PreparosDaMatriz::transacaoComEtag, Map.of("description", "Teste Nova"))),
            Map.entry("DELETE " + TRANSACOES + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::transacaoCriada, null)),
            // M-0051
            Map.entry("GET " + REGRAS, new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::regraCriada, null)),
            Map.entry("POST " + REGRAS, proprio(REGRA)),
            Map.entry("PATCH " + REGRAS + "/{id}", new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::regraCriada,
                    Map.of("priority", 7))),
            Map.entry("DELETE " + REGRAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::regraCriada, null)),
            // M-0050
            Map.entry("GET " + TRANSACOES,
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::transacaoListada, null)),
            // M-0052: «Mercado», do sistema
            Map.entry("PUT " + TRANSACOES + "/{id}/category", new Preparo(Posse.RECURSO_DE_DONO,
                    PreparosDaMatriz::transacaoComEtag,
                    Map.of("categoryId", "01940000-0000-7000-8000-000000000002"))),
            // M-0053
            Map.entry("GET /api/v1/tags",
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::tagEmUso, null)),
            // M-0054
            Map.entry("POST /api/v1/transfers",
                    new Preparo(Posse.PROPRIO, PreparosDaMatriz::duasContas, TRANSFERENCIA)),
            // M-0057: corpo com bytes vai como multipart
            Map.entry("POST " + ANEXOS, new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::semAnexo,
                    Map.of("file", BytesDeAnexo.pdf()))),
            Map.entry("GET " + ANEXOS,
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::anexoCriado, null)),
            Map.entry("GET " + ANEXOS + "/{attachmentId}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::anexoCriado, null)),
            Map.entry("DELETE " + ANEXOS + "/{attachmentId}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::anexoCriado, null)),
            // M-0056
            Map.entry("GET " + RECORRENCIAS,
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::recorrenciaCriada, null)),
            Map.entry("POST " + RECORRENCIAS,
                    new Preparo(Posse.PROPRIO, PreparosDaMatriz::contaCriada, RECORRENCIA)),
            Map.entry("PATCH " + RECORRENCIAS + "/{id}", new Preparo(Posse.RECURSO_DE_DONO,
                    PreparosDaMatriz::recorrenciaCriada, Map.of("description", "Teste Nova"))),
            Map.entry("DELETE " + RECORRENCIAS + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::recorrenciaCriada, null)),
            Map.entry("GET /api/v1/integrations/providers", new Preparo(Posse.PROPRIO, semNada(), null)),
            Map.entry("GET " + CONEXOES,
                    new Preparo(Posse.LISTAGEM_DE_DONO, PreparosDaMatriz::conexaoCriada, null)),
            Map.entry("POST " + CONEXOES,
                    new Preparo(Posse.PROPRIO, PreparosDaMatriz::consentimentoVigente, Map.of())),
            Map.entry("GET " + CONEXOES + "/{id}",
                    new Preparo(Posse.RECURSO_DE_DONO, PreparosDaMatriz::conexaoCriada, null)));

    private PreparosDaMatriz() {
    }

    public static String chave(Linha linha) {
        return linha.metodo() + " " + linha.caminho();
    }

    public static Preparo de(Linha linha) {
        Preparo preparo = PREPAROS.get(chave(linha));
        assertThat(preparo).as("preparo de %s em PreparosDaMatriz", chave(linha)).isNotNull();
        return preparo;
    }

    public static String caminho(Linha linha, Recurso recurso) {
        String caminho = linha.caminho();
        for (Map.Entry<String, String> p : recurso.parametros().entrySet()) {
            caminho = caminho.replace("{" + p.getKey() + "}", p.getValue());
        }
        assertThat(caminho).as("%s: a semente não preencheu todos os parâmetros", chave(linha)).doesNotContain("{");
        return caminho;
    }

    public static String caminhoQualquer(Linha linha) {
        return PARAMETRO.matcher(linha.caminho()).replaceAll(ID_QUALQUER);
    }

    /** O pedido válido mínimo da linha, com o token de quem pede. */
    public static RequestSpecification pedido(ApiClient api, Preparo preparo, Recurso recurso, String token) {
        RequestSpecification pedido = api.requisicao().header("Authorization", "Bearer " + token)
                .headers(recurso.cabecalhos());
        if (preparo.corpo() != null && preparo.corpo().get("file") instanceof byte[] arquivo) {
            return pedido.multiPart("file", "teste.pdf", arquivo, "application/pdf");
        }
        if (preparo.corpo() != null) {
            Map<String, Object> corpo = new LinkedHashMap<>(preparo.corpo());
            recurso.parametros().forEach((nome, valor) -> corpo.replaceAll(
                    (campo, atual) -> ("{" + nome + "}").equals(atual) ? valor : atual));
            pedido = pedido.contentType("application/json").body(Cadastros.json(corpo));
        }
        return pedido;
    }

    /** O que falta ou está errado no registro, sem subir a aplicação. */
    static List<String> faltas(Collection<Linha> linhas, Map<String, Preparo> preparos) {
        List<String> faltas = new ArrayList<>();
        Map<String, Linha> protegidas = new LinkedHashMap<>();
        linhas.stream().filter(l -> l.nivel() != Nivel.PUBLICO).forEach(l -> protegidas.put(chave(l), l));
        preparos.keySet().stream().filter(k -> !protegidas.containsKey(k))
                .forEach(k -> faltas.add("preparo sem linha protegida: " + k));
        protegidas.forEach((chave, linha) -> {
            Preparo preparo = preparos.get(chave);
            if (preparo == null) {
                faltas.add("linha sem preparo: " + chave);
                return;
            }
            List<String> nomes = PARAMETRO.matcher(linha.caminho()).results().map(r -> r.group(1)).toList();
            boolean temId = nomes.stream().anyMatch(n -> n.equals("id") || n.endsWith("Id"));
            if (temId && preparo.posse() != Posse.RECURSO_DE_DONO && linha.nivel() != Nivel.ADMIN) {
                faltas.add("rota com id sem a prova do item (d): " + chave);
            }
            if (preparo.posse() == Posse.RECURSO_DE_DONO && !temId) {
                faltas.add("recurso de dono em rota sem id: " + chave);
            }
            if (preparo.posse() == Posse.LISTAGEM_DE_DONO && !linha.metodo().equals("GET")) {
                faltas.add("listagem que não é GET: " + chave);
            }
            if ((preparo.posse() == Posse.ADMINISTRACAO) != (linha.nivel() == Nivel.ADMIN)) {
                faltas.add("posse de administração e nível ADMIN não combinam: " + chave);
            }
        });
        return faltas;
    }

    // ---- sementes ---------------------------------------------------------------------------------------------

    private static Semente semNada() {
        return (api, token) -> Recurso.NENHUM;
    }

    private static Preparo proprio(Map<String, Object> corpo) {
        return new Preparo(Posse.PROPRIO, semNada(), corpo);
    }

    private static Recurso etagDoPerfil(ApiClient api, String token) {
        String etag = api.requisicao().header("Authorization", "Bearer " + token).get(EU).header("ETag");
        assertThat(etag).as("ETag do GET").isNotBlank();
        return new Recurso(Map.of(), Map.of("If-Match", etag), null, null);
    }

    /** M-0013: revogar precisa de um consentimento opcional vigente; a hora dele só aparece para quem o concedeu. */
    private static Recurso consentimentoVigente(ApiClient api, String token) {
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Cadastros.json(CONCESSAO)).post(CONSENTIMENTOS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String concedidoEm = r.jsonPath().getString("grantedAt");
        assertThat(concedidoEm).isNotBlank();
        return new Recurso(Map.of("purpose", "BANK_SHARING"), Map.of(), null, concedidoEm);
    }

    /** M-0064: precisa do agregador ligado ({@code ComAgregador}) e do consentimento. */
    private static Recurso conexaoCriada(ApiClient api, String token) {
        consentimentoVigente(api, token);
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body("{}").post(CONEXOES);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String id = r.jsonPath().getString("id");
        return new Recurso(Map.of("id", id), Map.of(), CONEXOES + "/" + id, id);
    }

    /** M-0048: não há GET por id; o dono a vê na lista, que cabe numa página com as do sistema. */
    private static Recurso categoriaCriada(ApiClient api, String token) {
        String nome = "test-categoria-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Cadastros.json(Map.of("name", nome, "kind", "EXPENSE"))).post(CATEGORIAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Recurso(Map.of("id", r.jsonPath().getString("id")),
                Map.of("If-Match", "\"" + r.jsonPath().getLong("version") + "\""), CATEGORIAS + "?size=100", nome);
    }

    /** M-0051: não há GET por id; o dono a vê na lista, pelo padrão, que só ele tem. */
    private static Recurso regraCriada(ApiClient api, String token) {
        String padrao = "test-regra-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> corpo = new LinkedHashMap<>(REGRA);
        corpo.put("pattern", padrao);
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Cadastros.json(corpo)).post(REGRAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Recurso(Map.of("id", r.jsonPath().getString("id")),
                Map.of("If-Match", "\"" + r.jsonPath().getLong("version") + "\""), REGRAS + "?size=100", padrao);
    }

    /** M-0014: o primeiro recurso com id. */
    private static Recurso exportacaoPedida(ApiClient api, String token) {
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Cadastros.json(SENHA_ATUAL)).post(EXPORTACOES);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(202);
        String id = r.jsonPath().getString("id");
        return new Recurso(Map.of("id", id), Map.of(), EXPORTACOES + "/" + id, null);
    }

    /** M-0047: a conta do dono; o id dela é a marca da listagem. */
    private static Recurso contaCriada(ApiClient api, String token) {
        Response r = api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                .body(Cadastros.json(CONTA)).post(CONTAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String id = r.jsonPath().getString("id");
        return new Recurso(Map.of("id", id), Map.of(), CONTAS + "/" + id, id);
    }

    /** M-0054: as duas contas da transferência. */
    private static Recurso duasContas(ApiClient api, String token) {
        return new Recurso(Map.of("origem", contaCriada(api, token).parametros().get("id"), "destino",
                contaCriada(api, token).parametros().get("id")), Map.of(), null, null);
    }

    /** M-0049: o lançamento do dono, numa conta dele. */
    private static Recurso transacaoCriada(ApiClient api, String token) {
        Recurso conta = contaCriada(api, token);
        Response r = pedido(api, new Preparo(Posse.PROPRIO, semNada(), LANCAMENTO), conta, token).post(TRANSACOES);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String id = r.jsonPath().getString("id");
        return new Recurso(Map.of("id", id), Map.of(), TRANSACOES + "/" + id, null);
    }

    /** M-0050: na listagem, a marca é o id da transação. */
    private static Recurso transacaoListada(ApiClient api, String token) {
        String id = transacaoCriada(api, token).parametros().get("id");
        return new Recurso(Map.of(), Map.of(), null, id);
    }

    /** M-0053: na listagem de tags, a marca é o nome. */
    private static Recurso tagEmUso(ApiClient api, String token) {
        String nome = "test-matriz-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> corpo = new LinkedHashMap<>(LANCAMENTO);
        corpo.put("tags", List.of(nome));
        Response r = pedido(api, new Preparo(Posse.PROPRIO, semNada(), corpo), contaCriada(api, token), token)
                .post(TRANSACOES);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Recurso(Map.of(), Map.of(), null, nome);
    }

    /** M-0057: a transação do dono; ele a vê na lista de anexos dela. */
    private static Recurso semAnexo(ApiClient api, String token) {
        String id = transacaoCriada(api, token).parametros().get("id");
        return new Recurso(Map.of("id", id), Map.of(), TRANSACOES + "/" + id + "/attachments", null);
    }

    private static Recurso anexoCriado(ApiClient api, String token) {
        Recurso transacao = semAnexo(api, token);
        Response r = api.requisicao().header("Authorization", "Bearer " + token)
                .multiPart("file", "teste.pdf", BytesDeAnexo.pdf(), "application/pdf").post(transacao.leitura());
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Recurso(Map.of("id", transacao.parametros().get("id"), "attachmentId",
                r.jsonPath().getString("id")), Map.of(), transacao.leitura(), null);
    }

    /** M-0056: não há GET por id; o dono a vê na lista, pela descrição, que só ela tem. */
    private static Recurso recorrenciaCriada(ApiClient api, String token) {
        String descricao = "test-rec-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> corpo = new LinkedHashMap<>(RECORRENCIA);
        corpo.put("description", descricao);
        Response r = pedido(api, new Preparo(Posse.PROPRIO, semNada(), corpo), contaCriada(api, token), token)
                .post(RECORRENCIAS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Recurso(Map.of("id", r.jsonPath().getString("id")),
                Map.of("If-Match", "\"" + r.jsonPath().getLong("version") + "\""), RECORRENCIAS + "?size=100",
                descricao);
    }

    private static Recurso transacaoComEtag(ApiClient api, String token) {
        Recurso transacao = transacaoCriada(api, token);
        String etag = api.requisicao().header("Authorization", "Bearer " + token).get(transacao.leitura())
                .header("ETag");
        assertThat(etag).as("ETag da transação").isNotBlank();
        return new Recurso(transacao.parametros(), Map.of("If-Match", etag), transacao.leitura(), null);
    }

    private static Recurso contaComEtag(ApiClient api, String token) {
        Recurso conta = contaCriada(api, token);
        String etag = api.requisicao().header("Authorization", "Bearer " + token).get(conta.leitura()).header("ETag");
        assertThat(etag).as("ETag da conta").isNotBlank();
        return new Recurso(conta.parametros(), Map.of("If-Match", etag), conta.leitura(), conta.marca());
    }
}
