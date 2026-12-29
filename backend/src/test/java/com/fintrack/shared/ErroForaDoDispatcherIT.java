package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.web.CorrelationIdFilter;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaMatchers;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0032: o erro que nasce fora do {@code DispatcherServlet} (firewall do Spring Security, filtro, conector do Tomcat
 * e o pedido direto a {@code /error}) segue o catálogo do ADR-0004 (regras C1, C4, C6 e C7). Socket cru, porque o
 * cliente HTTP do JDK não envia linha de requisição, {@code Host} nem cabeçalho fora da forma.
 *
 * <p>A regra do {@code instance}: erro que chega à aplicação leva o caminho original sem query e sem o que vem a partir
 * do primeiro {@code ;}; erro recusado pelo conector leva {@code /}, porque o caminho não é confiável.
 */
@IntegrationTest
@Tag("contrato-http")
@Import(ErroForaDoDispatcherIT.FiltroQueEstoura.class)
class ErroForaDoDispatcherIT {

    private static final String SEGREDO_DA_EXCECAO = "segredo-exemplo-da-excecao";
    private static final String SESSAO_NA_URL = "exemplo-sessao-na-url";
    private static final String QUERY = "exemplo-query";
    private static final String ME = "/api/v1/users/me";
    /** O que o filtro de teste viu no MDC, por marca do pedido. */
    private static final Map<String, String> ID_NO_MDC = new ConcurrentHashMap<>();

    /** Um filtro de teste, logo depois do {@code CorrelationIdFilter}, que estoura quando o cabeçalho pede. */
    @TestConfiguration(proxyBeanMethods = false)
    static class FiltroQueEstoura {
        @Bean
        FilterRegistrationBean<HttpFilter> filtroQueEstoura() {
            var registro = new FilterRegistrationBean<HttpFilter>(new HttpFilter() {
                @Override
                protected void doFilter(HttpServletRequest pedido, HttpServletResponse resposta, FilterChain cadeia)
                        throws IOException, ServletException {
                    String marca = pedido.getHeader("X-Exemplo-Marca");
                    if (marca != null) {
                        ID_NO_MDC.put(marca, String.valueOf(MDC.get(CorrelationIdFilter.CHAVE)));
                    }
                    String tipo = pedido.getHeader("X-Exemplo-Estoura");
                    if ("excecao".equals(tipo)) {
                        throw new IllegalStateException(SEGREDO_DA_EXCECAO);
                    }
                    if ("erro".equals(tipo)) {
                        throw new AssertionError(SEGREDO_DA_EXCECAO);
                    }
                    cadeia.doFilter(pedido, resposta);
                }
            });
            registro.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
            return registro;
        }
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    // ---- o que chega à aplicação (firewall do Spring Security) --------------------------------------------------

    static Stream<Arguments> recusadosPeloFirewall() {
        return Stream.of(
                Arguments.of("GET", ME + ";jsessionid=" + SESSAO_NA_URL + "?segredo=" + QUERY, ME),
                Arguments.of("GET", "/api/v1//users/me?segredo=" + QUERY, "/api/v1//users/me"),
                Arguments.of("GET", "/api/v1/%2e/users/me", "/api/v1/%2e/users/me"),
                Arguments.of("GET", "/api/v1/x/%2e%2e/users/me", "/api/v1/x/%2e%2e/users/me"),
                Arguments.of("GET", "/api/v1/../users/me", "/api/v1/../users/me"),
                Arguments.of("GET", "/api/v1/%25", "/api/v1/%25"),
                Arguments.of("GET", "/api/v1/%0d%0a", "/api/v1/%0d%0a"),
                Arguments.of("FOO", ME, ME));
    }

    // prova: recusa do firewall sai no catálogo, com o id do cliente e sem path param nem query · mata:
    // BasicErrorController no /error; instance = "/error" ou o ERROR_REQUEST_URI cru; correlationId novo no despacho
    @ParameterizedTest
    @MethodSource("recusadosPeloFirewall")
    void deve_responder_request_rejected_quando_o_firewall_recusa(String metodo, String alvo, String instance)
            throws Exception {
        String id = UUID.randomUUID().toString();

        Resposta r = pedir(metodo, alvo, "X-Correlation-Id: " + id);

        exige(r, 400, "request-rejected", instance);
        assertThat(r.cabecalho("x-correlation-id")).isEqualTo(id);
        assertThat(r.bruta()).doesNotContain(SESSAO_NA_URL).doesNotContain(QUERY);
    }

    // prova: C7, o corpo é problem+json mesmo pedindo HTML ou XML · mata: manter a página Whitelabel; negociar o
    // Accept no despacho de erro (406 ou corpo vazio)
    @ParameterizedTest
    @ValueSource(strings = {"text/html", "application/xml"})
    void deve_responder_problem_json_quando_o_accept_pede_outro_formato(String accept) throws Exception {
        Resposta r = pedir("GET", ME + ";x=1", "Accept: " + accept);

        exige(r, 400, "request-rejected", ME);
    }

    // prova: o firewall continua recusando antes do controller · mata: afrouxar o StrictHttpFirewall
    // (setAllowSemicolon, setAllowUrlEncodedDoubleSlash) para o erro «sumir», que aqui criaria o usuário
    @ParameterizedTest
    @ValueSource(strings = {Cadastros.ROTA + ";x=1", "/api/v1//auth/register"})
    void deve_recusar_sem_chegar_ao_controller_quando_a_url_de_rota_publica_e_suspeita(String alvo) throws Exception {
        String email = Cadastros.emailUnico();
        String corpo = Cadastros.json(Cadastros.corpo(email));

        Resposta r = cru("POST " + alvo + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                + "Content-Type: application/json\r\nContent-Length: "
                + corpo.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + corpo);

        exige(r, 400, "request-rejected", alvo.replaceAll(";.*", ""));
        assertThat(jdbc.queryForObject("select count(*) from users where email::text = ?", Integer.class, email))
                .isZero();
    }

    // ---- TRACE: recusado pelo Tomcat, mas pela página de erro da aplicação --------------------------------------

    // prova: C1 e C6, 405 no catálogo com Allow e com id gerado (o filtro de correlação não roda aqui) · mata:
    // request-rejected para todo 4xx; perder o Allow; Allow «*»; correlationId nulo
    @Test
    void deve_responder_405_method_not_allowed_com_allow_quando_o_metodo_e_trace() throws Exception {
        Resposta r = pedir("TRACE", ME);

        exige(r, 405, "method-not-allowed", ME);
        assertThat(r.cabecalho("allow")).isNotBlank().doesNotContain("*").doesNotContain("TRACE");
    }

    // ---- exceção em filtro --------------------------------------------------------------------------------------

    // prova: 500 internal sem o texto nem a classe da exceção, também para Error · mata: tratar só Exception; detail
    // com ex.getMessage(); manter o BasicErrorController
    @ParameterizedTest
    @ValueSource(strings = {"excecao", "erro"})
    void deve_responder_500_internal_sem_vazar_quando_um_filtro_estoura(String tipo) throws Exception {
        String id = UUID.randomUUID().toString();

        Resposta r = pedir("GET", ME + "?segredo=" + QUERY, "X-Exemplo-Estoura: " + tipo, "X-Correlation-Id: " + id);

        exige(r, 500, "internal", ME);
        assertThat(r.cabecalho("x-correlation-id")).isEqualTo(id);
        assertThat(r.bruta()).doesNotContain(SEGREDO_DA_EXCECAO).doesNotContain(QUERY);
    }

    // prova: corpo de formulário quebrado não vira 500 anônimo; sem token a rota protegida é 401 · mata: deixar o
    // FormContentFilter ligado numa API que só fala JSON
    @ParameterizedTest
    @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
    void deve_responder_401_quando_o_formulario_quebrado_chega_sem_token(String metodo) throws Exception {
        String corpo = "a=%zz";

        Resposta r = cru(metodo + " " + ME + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                + "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: " + corpo.length()
                + "\r\n\r\n" + corpo);

        exige(r, 401, "unauthenticated", ME);
    }

    // ---- pedido direto a /error ---------------------------------------------------------------------------------

    static Stream<Arguments> pedidosDiretosAoError() {
        return Stream.of(
                Arguments.of("GET", "Accept: application/json"),
                Arguments.of("GET", "Accept: text/html"),
                Arguments.of("GET", "Authorization: Bearer test.fake.dummy"),
                Arguments.of("POST", "Content-Length: 0"));
    }

    // prova: /error sem erro é um endereço que não existe: 404, não 500 «999» nem 401 · mata: BasicErrorController;
    // ErrorController que assume status 500 sem o atributo do contêiner; tirar o /error dos públicos (401)
    @ParameterizedTest
    @MethodSource("pedidosDiretosAoError")
    void deve_responder_404_not_found_quando_o_error_e_pedido_direto(String metodo, String cabecalho) throws Exception {
        Resposta r = pedir(metodo, "/error?segredo=" + QUERY, cabecalho);

        exige(r, 404, "not-found", "/error");
        assertThat(r.bruta()).doesNotContain(QUERY);
    }

    // prova: guarda (verde antes e depois): o que não existe na porta da aplicação é 404 · mata: /error negado pela
    // segurança; tratador do /error que troca o status
    @Test
    void deve_continuar_404_quando_o_caminho_publico_nao_existe() throws Exception {
        exige(pedir("GET", "/actuator/env"), 404, "not-found", "/actuator/env");
    }

    // prova: guarda (verde antes e depois): rota protegida ou desconhecida sem token é 401 · mata: liberar /error/**
    // ou /api/** para «consertar» o erro
    @ParameterizedTest
    @ValueSource(strings = {ME, "/api/v1/nao-existe", "/error/x"})
    void deve_continuar_401_quando_nao_ha_token(String caminho) throws Exception {
        exige(pedir("GET", caminho), 401, "unauthenticated", caminho);
    }

    // ---- o que só o conector vê ---------------------------------------------------------------------------------

    static Stream<Arguments> recusadosPeloConector() {
        Map<String, Arguments> casos = new LinkedHashMap<>();
        casos.put("barra codificada", conector(get("/api/v1/users%2fme"), 400));
        casos.put("barra invertida codificada", conector(get("/api/v1/users%5cme"), 400));
        casos.put("barra invertida crua", conector(get("/api/v1\\users\\me"), 400));
        casos.put("%00", conector(get("/api/v1/%00"), 400));
        casos.put("percent-encoding inválido", conector(get("/api/v1/%zz?segredo=" + QUERY), 400));
        casos.put("caminho acima da raiz", conector(get("/../x"), 400));
        casos.put("cabeçalho de 20 mil", conector(get(ME, "X-Grande: " + "a".repeat(20_000)), 400));
        casos.put("cabeçalhos demais", conector(get(ME, ("X-A: 1\r\n".repeat(200)).strip()), 400));
        casos.put("linha de 20 mil", conector(get("/" + "a".repeat(20_000)), 414));
        casos.put("linha sem alvo", conector("GET\r\n\r\n", 400));
        casos.put("método que não é token", conector("G{T / HTTP/1.1\r\nHost: localhost\r\n\r\n", 400));
        casos.put("sem Host", conector("GET / HTTP/1.1\r\nConnection: close\r\n\r\n", 400));
        casos.put("Host inválido", conector("GET / HTTP/1.1\r\nHost: a b<\r\nConnection: close\r\n\r\n", 400));
        casos.put("dois Host", conector("GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\nConnection: close\r\n\r\n", 400));
        casos.put("Content-Length não numérico",
                conector("POST / HTTP/1.1\r\nHost: localhost\r\nContent-Length: abc\r\n\r\n", 400));
        casos.put("Expect desconhecido", conector(get(ME, "Expect: exemplo"), 417));
        casos.put("versão HTTP/9.9", conector("GET / HTTP/9.9\r\nHost: localhost\r\n\r\n", 505));
        casos.put("Transfer-Encoding desconhecido",
                conector("POST / HTTP/1.1\r\nHost: localhost\r\nTransfer-Encoding: exemplo\r\n\r\n", 501));
        casos.put("CONNECT", conector("CONNECT localhost:80 HTTP/1.1\r\nHost: localhost\r\n\r\n", 501));
        return casos.entrySet().stream()
                .map(c -> Arguments.of(c.getKey(), c.getValue().get()[0], c.getValue().get()[1]));
    }

    // prova: C1, C4 e C7 no conector: sem HTML nem versão do Tomcat, com o status que o conector já dava · mata: a
    // ErrorReportValve padrão; tudo virar 400; 5xx como request-rejected; corpo sem correlationId
    @ParameterizedTest(name = "{0}")
    @MethodSource("recusadosPeloConector")
    void deve_responder_no_catalogo_quando_o_conector_recusa(String caso, String pedido, int status) throws Exception {
        Resposta r = cru(pedido);

        exige(r, status, status >= 500 ? "internal" : "request-rejected", "/");
        assertThat(r.bruta()).doesNotContain(QUERY).doesNotContain("aaaaaaaaaa");
    }

    // prova: com os cabeçalhos lidos, o conector devolve o id do cliente · mata: sempre gerar um id novo
    @Test
    void deve_repetir_o_correlation_id_do_cliente_quando_o_conector_recusa_a_url() throws Exception {
        String id = UUID.randomUUID().toString();

        Resposta r = pedir("GET", "/api/v1/%zz", "X-Correlation-Id: " + id);

        exige(r, 400, "request-rejected", "/");
        assertThat(r.cabecalho("x-correlation-id")).isEqualTo(id);
    }

    // prova: id que não é UUID não é ecoado, como no CorrelationIdFilter · mata: copiar o cabeçalho sem validar
    // (injeção no corpo e no log)
    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/%zz", ME + ";x=1"})
    void deve_gerar_o_correlation_id_quando_o_do_cliente_nao_e_uuid(String alvo) throws Exception {
        Resposta r = pedir("GET", alvo, "X-Correlation-Id: exemplo-nao-uuid");

        assertThat(r.status()).isEqualTo(400);
        assertThat(r.bruta()).doesNotContain("exemplo-nao-uuid");
        assertThat(r.cabecalho("x-correlation-id")).as("header X-Correlation-Id").isNotBlank();
        assertThat(UUID.fromString(r.cabecalho("x-correlation-id"))).isNotNull();
    }

    static Stream<Arguments> semUuidDoCliente() {
        String naoUuid = "X-Correlation-Id: exemplo-nao-uuid";
        String estoura = "X-Exemplo-Estoura: excecao";
        return Stream.of(
                Arguments.of(ME + ";x=1", new String[] {}, 400, "request-rejected"),
                Arguments.of(ME + ";x=1", new String[] {naoUuid}, 400, "request-rejected"),
                Arguments.of(ME, new String[] {estoura}, 500, "internal"),
                Arguments.of(ME, new String[] {estoura, naoUuid}, 500, "internal"));
    }

    // prova: sem id do cliente, ou com um que não é UUID, o corpo e o cabeçalho do erro despachado levam o id que o
    // CorrelationIdFilter pôs no MDC, o mesmo do log · mata: ignorar o id já posto na resposta e recalcular do pedido
    // no despacho (o corpo deixa de casar com o log)
    @ParameterizedTest
    @MethodSource("semUuidDoCliente")
    void deve_manter_o_correlation_id_do_filtro_quando_o_cliente_nao_manda_uuid(String alvo, String[] cabecalhos,
            int status, String codigo) throws Exception {
        String marca = UUID.randomUUID().toString();
        String[] comMarca = Stream.concat(Stream.of("X-Exemplo-Marca: " + marca), Stream.of(cabecalhos))
                .toArray(String[]::new);

        Resposta r = pedir("GET", alvo, comMarca);

        exige(r, status, codigo, ME);
        assertThat(r.cabecalho("x-correlation-id")).isEqualTo(ID_NO_MDC.get(marca));
    }

    // ---- apoio --------------------------------------------------------------------------------------------------

    private record Resposta(int status, Map<String, String> cabecalhos, String corpo, String bruta) {
        String cabecalho(String nome) {
            return cabecalhos.getOrDefault(nome, "");
        }
    }

    private static void exige(Resposta r, int status, String codigo, String instance) {
        assertThat(r.status()).as("status (resposta: %s)", r.bruta()).isEqualTo(status);
        assertThat(r.cabecalho("content-type")).as("Content-Type").startsWith("application/problem+json");
        Map<String, Object> corpo = JsonPath.read(r.corpo(), "$");
        assertThat(corpo).containsOnlyKeys("type", "title", "status", "detail", "instance", "correlationId");
        assertThat(corpo.get("type")).isEqualTo("urn:fintrack:problem:" + codigo);
        assertThat(corpo.get("status")).isEqualTo(status);
        assertThat(corpo.get("title")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".title"));
        assertThat(corpo.get("detail")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".detail"));
        assertThat(corpo.get("instance")).isEqualTo(instance);
        String id = r.cabecalho("x-correlation-id");
        assertThat(id).as("header X-Correlation-Id").isNotBlank();
        assertThat(UUID.fromString(id)).hasToString(id);
        assertThat(corpo.get("correlationId")).isEqualTo(id);
        ProblemaMatchers.semVazamento(r.corpo());
        assertThat(r.bruta()).doesNotContainIgnoringCase("tomcat").doesNotContainIgnoringCase("<html")
                .doesNotContain("\"timestamp\"");
    }

    private static Arguments conector(String pedido, int status) {
        return Arguments.of(pedido, status);
    }

    private static String get(String alvo, String... cabecalhos) {
        return montar("GET", alvo, cabecalhos);
    }

    private static String montar(String metodo, String alvo, String... cabecalhos) {
        StringBuilder pedido = new StringBuilder(metodo + " " + alvo
                + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n");
        for (String cabecalho : cabecalhos) {
            pedido.append(cabecalho).append("\r\n");
        }
        return pedido.append("\r\n").toString();
    }

    private Resposta pedir(String metodo, String alvo, String... cabecalhos) throws IOException {
        return cru(montar(metodo, alvo, cabecalhos));
    }

    private Resposta cru(String pedido) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Socket socket = new Socket("localhost", porta)) {
            socket.setSoTimeout(10_000);
            try {
                socket.getOutputStream().write(pedido.getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().flush();
            } catch (IOException e) {
                // o servidor pode fechar antes de ler tudo; a resposta já escrita ainda se lê
            }
            byte[] buffer = new byte[4096];
            try {
                int n;
                while ((n = socket.getInputStream().read(buffer)) > 0) {
                    bytes.write(buffer, 0, n);
                    if (completa(bytes)) {
                        break;
                    }
                }
            } catch (IOException e) {
                // reset ou espera esgotada depois da resposta: o que chegou basta
            }
        }
        return ler(bytes.toByteArray());
    }

    private static boolean completa(ByteArrayOutputStream bytes) {
        String texto = bytes.toString(StandardCharsets.ISO_8859_1);
        int fim = texto.indexOf("\r\n\r\n");
        return fim >= 0 && texto.substring(0, fim).toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked")
                && texto.endsWith("\r\n0\r\n\r\n");
    }

    /** Separa status, cabeçalhos e corpo; desfaz o {@code chunked}, contado em bytes. */
    private static Resposta ler(byte[] bytes) {
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        int fim = latin.indexOf("\r\n\r\n");
        assertThat(fim).as("resposta HTTP (veio: %s)", latin).isPositive();
        String[] linhas = latin.substring(0, fim).split("\r\n");
        Map<String, String> cabecalhos = new LinkedHashMap<>();
        for (int i = 1; i < linhas.length; i++) {
            int dois = linhas[i].indexOf(':');
            String nome = linhas[i].substring(0, dois).toLowerCase(Locale.ROOT);
            cabecalhos.put(nome, linhas[i].substring(dois + 1).strip());
        }
        String corpo = latin.substring(fim + 4);
        if ("chunked".equalsIgnoreCase(cabecalhos.get("transfer-encoding"))) {
            StringBuilder inteiro = new StringBuilder();
            int p = 0;
            while (true) {
                int quebra = corpo.indexOf("\r\n", p);
                int tamanho = Integer.parseInt(corpo.substring(p, quebra).strip(), 16);
                if (tamanho == 0) {
                    break;
                }
                inteiro.append(corpo, quebra + 2, quebra + 2 + tamanho);
                p = quebra + 2 + tamanho + 2;
            }
            corpo = inteiro.toString();
        }
        return new Resposta(Integer.parseInt(linhas[0].substring(9, 12)), cabecalhos,
                new String(corpo.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8),
                new String(bytes, StandardCharsets.UTF_8));
    }
}
