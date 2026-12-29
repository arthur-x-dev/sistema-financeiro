package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.problem.ManipuladorDeProblemas;
import com.fintrack.shared.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * M-0044: falha depois que a resposta já começou a sair. Tomcat real (o MockMvc não tem buffer nem conexão), com os
 * pacotes {@code shared.problem} e {@code shared.web} e nada de banco. A configuração é um {@code @Configuration}
 * aninhado, e não {@code @SpringBootConfiguration}, para os testes da aplicação não o acharem.
 */
@SpringBootTest(classes = RespostaComecadaTest.Aplicacao.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
@Tag("contrato-http")
class RespostaComecadaTest {

    private static final String MARCA = "test-estouro-de-proposito";

    /** O elemento de índice {@code explodeEm} estoura na hora de virar JSON. */
    public static final class Item {
        private final int indice;
        private final int explodeEm;

        Item(int indice, int explodeEm) {
            this.indice = indice;
            this.explodeEm = explodeEm;
        }

        public String getTexto() {
            if (indice == explodeEm) {
                throw new IllegalStateException(MARCA);
            }
            return "x".repeat(100);
        }
    }

    @RestController
    static class Controlador {

        @GetMapping("/parcial/json/{antes}")
        List<Item> json(@PathVariable("antes") int antes) {
            List<Item> itens = new ArrayList<>();
            for (int i = 0; i <= antes; i++) {
                itens.add(new Item(i, antes));
            }
            return itens;
        }

        @GetMapping("/parcial/manual")
        void manual(HttpServletResponse resposta) throws IOException {
            resposta.setContentType("application/json");
            resposta.getOutputStream().write("{\"a\": [1,".getBytes(StandardCharsets.US_ASCII));
            resposta.flushBuffer();
            throw new IllegalStateException(MARCA);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
        WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class,
        MessageSourceAutoConfiguration.class})
    @ComponentScan(basePackageClasses = {ManipuladorDeProblemas.class, CorrelationIdFilter.class})
    @Import(Controlador.class)
    static class Aplicacao {
    }

    private record Resposta(String cabeca, String corpo, boolean completa) {
    }

    @Value("${local.server.port}")
    int porta;

    // prova: falha depois de a resposta sair não anexa o ProblemDetail ao corpo, e o cliente não toma o pedaço por
    // resposta inteira (o Jackson, por padrão, fecha os colchetes e o pedaço vira JSON válido) · mata: não conferir
    // isCommitted; só devolver null no tratador, deixando o JSON parcial bem formado
    @Test
    void deve_entregar_resposta_visivelmente_incompleta_quando_o_json_falha_no_meio(CapturedOutput saida)
            throws Exception {
        Resposta r = pedir("/parcial/json/300");

        assertThat(r.cabeca()).startsWith("HTTP/1.1 200");
        assertThat(r.corpo()).startsWith("[{\"texto\"").doesNotContain("urn:fintrack:problem", "correlationId");
        assertThat(r.completa() && ehJson(r.corpo())).as("o pedaço passa por resposta inteira").isFalse();
        assertThat(saida.getAll()).contains(MARCA, "ERROR");
    }

    // prova: o mesmo no tratador de Exception, que não passa pelo handleExceptionInternal · mata: conferir
    // isCommitted só no handleExceptionInternal
    @Test
    void deve_nao_anexar_o_erro_quando_o_handler_falha_depois_de_escrever(CapturedOutput saida) throws Exception {
        Resposta r = pedir("/parcial/manual");

        assertThat(r.cabeca()).startsWith("HTTP/1.1 200");
        assertThat(r.corpo()).isEqualTo("{\"a\": [1,");
        assertThat(saida.getAll()).contains(MARCA, "ERROR");
    }

    // prova: GUARDA, enquanto nada saiu o erro é o 500 inteiro e só ele · mata: desistir do ProblemDetail em toda
    // falha de escrita
    @Test
    void deve_responder_500_problem_detail_quando_o_json_falha_antes_de_sair() throws Exception {
        Resposta r = pedir("/parcial/json/3");

        assertThat(r.cabeca()).startsWith("HTTP/1.1 500").contains("Content-Type: application/problem+json");
        assertThat(r.completa()).isTrue();
        assertThat(r.corpo()).startsWith("{").contains("urn:fintrack:problem:internal").doesNotContain("xxx", MARCA);
        assertThat(ehJson(r.corpo())).isTrue();
    }

    private static boolean ehJson(String corpo) {
        try {
            JsonMapper.builder().build().readTree(corpo);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Socket cru: um cliente HTTP esconderia o que veio antes de a conexão cair. */
    private Resposta pedir(String rota) throws IOException {
        ByteArrayOutputStream recebido = new ByteArrayOutputStream();
        boolean caiu = false;
        try (Socket conexao = new Socket("localhost", porta)) {
            conexao.setSoTimeout(10_000);
            conexao.getOutputStream().write(("GET " + rota + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            InputStream entrada = conexao.getInputStream();
            try {
                entrada.transferTo(recebido);
            } catch (IOException e) {
                caiu = true;
            }
        }
        // ISO-8859-1: um caractere por byte, para os tamanhos dos blocos fecharem
        String tudo = recebido.toString(StandardCharsets.ISO_8859_1);
        int fim = tudo.indexOf("\r\n\r\n");
        String cabeca = tudo.substring(0, fim);
        String resto = tudo.substring(fim + 4);
        if (!cabeca.contains("Transfer-Encoding: chunked")) {
            return new Resposta(cabeca, utf8(resto), !caiu);
        }
        StringBuilder corpo = new StringBuilder();
        int i = 0;
        while (true) {
            int quebra = resto.indexOf("\r\n", i);
            if (quebra < 0) {
                return new Resposta(cabeca, utf8(corpo.toString()), false);
            }
            int tamanho = Integer.parseInt(resto.substring(i, quebra), 16);
            if (tamanho == 0) {
                return new Resposta(cabeca, utf8(corpo.toString()), !caiu);
            }
            int inicio = quebra + 2;
            corpo.append(resto, inicio, Math.min(resto.length(), inicio + tamanho));
            i = inicio + tamanho + 2;
            if (i > resto.length()) {
                return new Resposta(cabeca, utf8(corpo.toString()), false);
            }
        }
    }

    private static String utf8(String bytesComoLatin1) {
        return new String(bytesComoLatin1.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }
}
