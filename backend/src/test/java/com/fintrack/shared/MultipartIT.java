package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaMatchers;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0041: nenhuma rota recebe upload, então a aplicação não lê corpo {@code multipart/*}. O pedido é respondido como
 * qualquer outro de formato não aceito (415 na rota JSON, 404 no que não existe, 405 no método errado, 401 sem token),
 * esteja o corpo inteiro, truncado, malformado ou grande. Nunca 500, e nada do corpo no log. Socket cru, porque o
 * cliente HTTP do JDK não corta o corpo no meio.
 *
 * <p>M-0057: o envio de comprovante religa o multipart só na rota dele ({@code AnexosE2E}). Estes casos valem para as
 * outras; só muda o da rota que lê parâmetro, em que o Tomcat lê o corpo e responde 400.
 */
@IntegrationTest
@Tag("contrato-http")
@ExtendWith(OutputCaptureExtension.class)
class MultipartIT {

    private static final String FRONTEIRA = "fronteira-exemplo-m0041";
    private static final String MARCA = "segredo-exemplo-no-corpo";
    private static final String MULTIPART = "multipart/form-data; boundary=" + FRONTEIRA;
    private static final String ABRE = "--" + FRONTEIRA + "\r\n";
    private static final String CAMPO = ABRE + "Content-Disposition: form-data; name=\"exemplo_parte\"\r\n\r\n"
            + MARCA + "\r\n";
    private static final String FECHA = "--" + FRONTEIRA + "--\r\n";
    private static final String ME = "/api/v1/users/me";
    private static final String JSON = "application/json";

    private static String token;

    @Value("${local.server.port}")
    int porta;

    @Value("${local.management.port}")
    int portaDeGestao;

    @Autowired
    JdbcTemplate jdbc;

    // ---- rota pública --------------------------------------------------------------------------------------------

    private static String arquivo(String nomeDoArquivo) {
        return ABRE + "Content-Disposition: form-data; name=\"a\"; " + nomeDoArquivo + "\r\n\r\nx\r\n" + FECHA;
    }

    static Stream<Arguments> ilegiveis() {
        return Stream.of(
                Arguments.of("truncado", MULTIPART, CAMPO),
                Arguments.of("truncado no cabeçalho da parte", MULTIPART, ABRE + "Content-Disp"),
                Arguments.of("sem boundary", "multipart/form-data", CAMPO + FECHA),
                Arguments.of("boundary vazio", "multipart/form-data; boundary=", MARCA),
                Arguments.of("parte sem cabeçalho", MULTIPART, ABRE + "\r\n" + MARCA + "\r\n" + FECHA),
                Arguments.of("multipart/mixed truncado", "multipart/mixed; boundary=" + FRONTEIRA, CAMPO),
                Arguments.of("tipo em maiúsculas", "Multipart/Form-Data; boundary=" + FRONTEIRA, CAMPO),
                Arguments.of("sem subtipo", "multipart/", CAMPO),
                Arguments.of("boundary de 5 mil", "multipart/form-data; boundary=" + "b".repeat(5000), MARCA),
                Arguments.of("nome de arquivo com NUL", MULTIPART, arquivo("filename=\"a\0" + MARCA + "\"")),
                Arguments.of("filename* inválido", MULTIPART, arquivo("filename*=utf-8''%zz" + MARCA)),
                Arguments.of("filename RFC 2047 inválido", MULTIPART,
                        arquivo("filename=\"=?" + MARCA + "?B?!!?=\"")));
    }

    // prova: corpo ilegível é erro do cliente, no catálogo, sem log de erro nem o corpo no log · mata: multipart
    // ligado sem tratador (500 internal com MultipartException em ERROR); tratador que loga a exceção ou o corpo
    @ParameterizedTest(name = "{0}")
    @MethodSource("ilegiveis")
    void deve_responder_415_quando_o_multipart_ilegivel_chega_na_rota_publica(String caso, String tipo, String corpo,
            CapturedOutput saida) throws Exception {
        int antes = saida.getAll().length();

        Resposta r = enviar("POST", Cadastros.ROTA, tipo, corpo);

        exigeNaoAceito(r, Cadastros.ROTA);
        semRastro(saida.getAll().substring(antes));
    }

    static Stream<Arguments> grandes() {
        return Stream.of(
                Arguments.of("arquivo de 1,5 MB", ABRE
                        + "Content-Disposition: form-data; name=\"a\"; filename=\"g.bin\"\r\n\r\n"
                        + "x".repeat(1536 * 1024) + "\r\n" + FECHA),
                Arguments.of("60 partes", CAMPO.repeat(60) + FECHA),
                Arguments.of("cabeçalho de parte de 2 mil", ABRE + "Content-Disposition: form-data; name=\""
                        + "a".repeat(2000) + "\"\r\n\r\nx\r\n" + FECHA));
    }

    // prova: o corpo não é lido, então tamanho e número de partes não mudam a resposta da rota · mata: multipart
    // ligado (413 content-too-large), mesmo com um tratador que só acerte o MultipartException
    @ParameterizedTest(name = "{0}")
    @MethodSource("grandes")
    void deve_responder_415_quando_o_multipart_grande_chega_na_rota_publica(String caso, String corpo)
            throws Exception {
        exigeNaoAceito(enviar("POST", Cadastros.ROTA, MULTIPART, corpo), Cadastros.ROTA);
    }

    // prova: GUARDA do comportamento atual (verde antes e depois): multipart bem formado é 415 na rota JSON · mata:
    // tratador que responde 400 a todo multipart; tirar o consumes da rota
    @Test
    void deve_continuar_415_quando_o_multipart_e_bem_formado() throws Exception {
        exigeNaoAceito(enviar("POST", Cadastros.ROTA, MULTIPART, CAMPO + FECHA), Cadastros.ROTA);
    }

    // ---- as outras rotas -----------------------------------------------------------------------------------------

    // prova: C6, o 415 do PATCH leva Accept e Accept-Patch · mata: resposta montada à mão, sem os cabeçalhos; 500
    @Test
    void deve_responder_415_com_accept_patch_quando_o_multipart_truncado_chega_no_patch_autenticado()
            throws Exception {
        Resposta r = enviar("PATCH", ME, MULTIPART, CAMPO, "Authorization: Bearer " + token());

        exigeNaoAceito(r, ME);
        assertThat(r.cabecalho("accept-patch")).contains(JSON);
    }

    static Stream<Arguments> semRotaQueAceite() {
        return Stream.of(
                Arguments.of("POST", ME, true, 405, "method-not-allowed"),
                Arguments.of("POST", "/api/v1/nao-existe", true, 404, "not-found"),
                Arguments.of("POST", "/error", false, 404, "not-found"),
                Arguments.of("POST", "/actuator/env", false, 404, "not-found"));
    }

    // prova: o defeito sai antes de achar a rota, e a resposta é a da rota que não existe ou do método errado · mata:
    // tratador que responde 400 antes do roteamento; multipart desligado só para /api/v1/auth; 500
    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("semRotaQueAceite")
    void deve_responder_como_a_rota_quando_o_multipart_truncado_chega_onde_nada_o_aceita(String metodo, String rota,
            boolean autenticado, int status, String codigo, CapturedOutput saida) throws Exception {
        String[] cabecalhos = autenticado ? new String[] {"Authorization: Bearer " + token()} : new String[0];
        int antes = saida.getAll().length();

        Resposta r = enviar(metodo, rota, MULTIPART, CAMPO, cabecalhos);

        exige(r, status, codigo, rota);
        if (status == 405) {
            assertThat(r.cabecalho("allow")).contains("GET").doesNotContain("POST");
        }
        semRastro(saida.getAll().substring(antes));
    }

    // prova: GUARDA do comportamento atual (verde antes e depois): a segurança recusa antes de olhar o corpo · mata:
    // um filtro de multipart posto antes da segurança
    @Test
    void deve_continuar_401_quando_o_multipart_truncado_chega_sem_token_na_rota_protegida() throws Exception {
        exige(enviar("PATCH", ME, MULTIPART, CAMPO), 401, "unauthenticated", ME);
    }

    // M-0057: com o multipart religado para o comprovante, o próprio Tomcat lê o corpo quando a rota pede um parâmetro
    // prova: corpo quebrado ali é erro do cliente, nunca 500 · mata: MultipartException sem tratador (500 internal com
    // ERROR), como fica com o resolvedor de leitura tardia em todas as rotas
    @Test
    void deve_responder_400_quando_o_multipart_truncado_chega_numa_rota_com_parametro(CapturedOutput saida)
            throws Exception {
        String email = cadastrar();
        jdbc.update("update users set roles = array['USER','ADMIN']::text[] where email::text = ?", email);
        try {
            String admin = entrar(email);
            int antes = saida.getAll().length();

            Resposta r = enviar("GET", "/api/v1/admin/users?size=1", MULTIPART, CAMPO,
                    "Authorization: Bearer " + admin);

            exige(r, 400, "request-rejected", "/api/v1/admin/users");
            semRastro(saida.getAll().substring(antes));
        } finally {
            jdbc.update("update users set roles = array['USER']::text[] where email::text = ?", email);
        }
    }

    // ---- porta de gestão -----------------------------------------------------------------------------------------

    // prova: o contexto de gestão também não lê multipart, e a sonda de saúde responde · mata: multipart ligado (o
    // contexto filho herda o resolvedor, o servlet de gestão não tem a configuração de multipart e todo pedido dá 500)
    @Test
    void deve_responder_200_quando_o_multipart_truncado_chega_na_saude_da_porta_de_gestao(CapturedOutput saida)
            throws Exception {
        int antes = saida.getAll().length();

        Resposta r = cru(portaDeGestao, "GET", "/actuator/health", MULTIPART, CAMPO, CAMPO.length());

        assertThat(r.status()).as("status (corpo: %s)", r.corpo()).isEqualTo(200);
        semRastro(saida.getAll().substring(antes));
    }

    // ---- conexão que cai no meio do corpo ------------------------------------------------------------------------

    // prova: o corpo que para antes do Content-Length não é lido · mata: multipart ligado (400 request-rejected, o
    // pedido ainda é lido antes de achar a rota)
    @Test
    void deve_responder_415_quando_a_conexao_cai_no_meio_do_multipart(CapturedOutput saida) throws Exception {
        int antes = saida.getAll().length();

        Resposta r = cortado("POST", Cadastros.ROTA, MULTIPART, CAMPO);

        exigeNaoAceito(r, Cadastros.ROTA);
        semRastro(saida.getAll().substring(antes));
    }

    // prova: GUARDA do comportamento atual (verde antes e depois): o JSON cortado é 400, não 500 · mata: tratador
    // largo de IOException que responda 500; logar o erro de leitura
    @Test
    void deve_continuar_400_quando_a_conexao_cai_no_meio_do_json(CapturedOutput saida) throws Exception {
        int antes = saida.getAll().length();

        Resposta r = cortado("POST", Cadastros.ROTA, JSON, "{\"email\":\"" + MARCA);

        exige(r, 400, "request-rejected", Cadastros.ROTA);
        semRastro(saida.getAll().substring(antes));
    }

    // ---- apoio ---------------------------------------------------------------------------------------------------

    private record Resposta(int status, Map<String, String> cabecalhos, String corpo) {
        String cabecalho(String nome) {
            return cabecalhos.getOrDefault(nome, "");
        }
    }

    private static void exigeNaoAceito(Resposta r, String instance) {
        exige(r, 415, "unsupported-media-type", instance);
        assertThat(r.cabecalho("accept")).contains(JSON);
    }

    private static void exige(Resposta r, int status, String codigo, String instance) {
        assertThat(r.status()).as("status (corpo: %s)", r.corpo()).isEqualTo(status);
        assertThat(r.cabecalho("content-type")).as("Content-Type").startsWith("application/problem+json");
        Map<String, Object> corpo = JsonPath.read(r.corpo(), "$");
        assertThat(corpo).containsOnlyKeys("type", "title", "status", "detail", "instance", "correlationId");
        assertThat(corpo.get("type")).isEqualTo("urn:fintrack:problem:" + codigo);
        assertThat(corpo.get("status")).isEqualTo(status);
        assertThat(corpo.get("title")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".title"));
        assertThat(corpo.get("detail")).isEqualTo(Mensagens.ptBr("problem." + codigo + ".detail"));
        assertThat(corpo.get("instance")).isEqualTo(instance);
        assertThat(corpo.get("correlationId")).isEqualTo(r.cabecalho("x-correlation-id"));
        ProblemaMatchers.semVazamento(r.corpo());
    }

    private static void semRastro(String log) {
        assertThat(log).doesNotContain("Erro inesperado").doesNotContain("MultipartException")
                .doesNotContain(MARCA);
    }

    /** Um usuário por JVM basta: o token só serve para passar da segurança. */
    private String token() throws IOException {
        if (token == null) {
            token = entrar(cadastrar());
        }
        return token;
    }

    private String cadastrar() throws IOException {
        String email = Cadastros.emailUnico();
        assertThat(enviar("POST", Cadastros.ROTA, JSON, Cadastros.json(Cadastros.corpo(email))).status())
                .isEqualTo(201);
        return email;
    }

    private String entrar(String email) throws IOException {
        Resposta login = enviar("POST", "/api/v1/auth/login", JSON,
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)));
        return JsonPath.read(login.corpo(), "$.accessToken");
    }

    private Resposta enviar(String metodo, String alvo, String tipo, String corpo, String... cabecalhos)
            throws IOException {
        return cru(porta, metodo, alvo, tipo, corpo, corpo.length(), cabecalhos);
    }

    /** Anuncia mais bytes do que manda e fecha a escrita: o servidor vê o fim do fluxo no meio do corpo. */
    private Resposta cortado(String metodo, String alvo, String tipo, String corpo) throws IOException {
        return cru(porta, metodo, alvo, tipo, corpo, corpo.length() + 5000);
    }

    private Resposta cru(int destino, String metodo, String alvo, String tipo, String corpo, int anunciado,
            String... cabecalhos) throws IOException {
        StringBuilder pedido = new StringBuilder(metodo + " " + alvo
                + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nX-Correlation-Id: " + UUID.randomUUID()
                + "\r\nContent-Type: " + tipo + "\r\nContent-Length: " + anunciado + "\r\n");
        for (String cabecalho : cabecalhos) {
            pedido.append(cabecalho).append("\r\n");
        }
        pedido.append("\r\n").append(corpo);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Socket socket = new Socket("localhost", destino)) {
            socket.setSoTimeout(10_000);
            try {
                socket.getOutputStream().write(pedido.toString().getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().flush();
                if (anunciado > corpo.length()) {
                    socket.shutdownOutput();
                }
            } catch (IOException e) {
                // o servidor pode fechar antes de ler tudo; a resposta já escrita ainda se lê
            }
            try {
                socket.getInputStream().transferTo(bytes);
            } catch (IOException e) {
                // reset ou espera esgotada depois da resposta: o que chegou basta
            }
        }
        return ler(bytes.toByteArray());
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
            cabecalhos.put(linhas[i].substring(0, dois).toLowerCase(Locale.ROOT),
                    linhas[i].substring(dois + 1).strip());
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
                new String(corpo.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8));
    }
}
