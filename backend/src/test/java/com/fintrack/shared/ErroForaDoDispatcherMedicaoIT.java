package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

/**
 * MEDIÇÃO, não contrato (ADR-0004, P3): o que a aplicação devolve quando o erro nasce fora do
 * {@code DispatcherServlet}, isto é, no conector do Tomcat ou no firewall do Spring Security, e vai para
 * {@code /error} (atendido pelo {@code BasicErrorController}, que não usa o catálogo). Socket cru, porque o cliente
 * HTTP do JDK não envia linha de requisição nem cabeçalho fora do limite.
 *
 * <p>O teste só afirma que o servidor responde um 4xx e fecha a conexão; o que cada caso devolve (status,
 * {@code Content-Type}, corpo) é impresso com o prefixo {@code MEDICAO} e transcrito em «Buraco declarado» da
 * ficha M-0024. Ele não prende o comportamento atual: se a resposta virar {@code ProblemDetail}, continua verde e a
 * ficha que fechar o buraco troca a medição por afirmação.
 */
@IntegrationTest
@Tag("contrato-http")
class ErroForaDoDispatcherMedicaoIT {

    @Value("${local.server.port}")
    int porta;

    private String cru(String linhaDeRequisicao, String cabecalhoExtra) throws Exception {
        try (Socket s = new Socket("localhost", porta)) {
            s.setSoTimeout(10_000);
            String pedido = linhaDeRequisicao + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                    + cabecalhoExtra + "\r\n";
            try {
                s.getOutputStream().write(pedido.getBytes(StandardCharsets.ISO_8859_1));
                s.getOutputStream().flush();
            } catch (java.io.IOException e) {
                // o servidor pode fechar antes de ler tudo; a resposta já escrita ainda se lê
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] buffer = new byte[4096];
            try {
                int n;
                while ((n = in.read(buffer)) > 0) {
                    bytes.write(buffer, 0, n);
                }
            } catch (java.io.IOException e) {
                // reset depois da resposta: o que chegou basta
            }
            return bytes.toString(StandardCharsets.ISO_8859_1);
        }
    }

    private static int status(String resposta) {
        return Integer.parseInt(resposta.substring(9, 12));
    }

    private static String resumo(String resposta) {
        int fim = resposta.indexOf("\r\n\r\n");
        String cabecalhos = fim < 0 ? resposta : resposta.substring(0, fim);
        String corpo = fim < 0 ? "" : resposta.substring(fim + 4).replaceAll("\\s+", " ");
        String tipo = cabecalhos.lines().filter(l -> l.toLowerCase().startsWith("content-type:")).findFirst()
                .orElse("(sem Content-Type)");
        String correlacao = cabecalhos.lines().filter(l -> l.toLowerCase().startsWith("x-correlation-id:"))
                .findFirst().map(l -> "com X-Correlation-Id").orElse("sem X-Correlation-Id");
        return cabecalhos.lines().findFirst().orElse("") + " | " + tipo + " | " + correlacao + " | corpo: "
                + (corpo.length() > 160 ? corpo.substring(0, 160) + "…" : corpo);
    }

    @Test
    void deve_medir_o_que_sai_quando_o_erro_nasce_fora_do_dispatcher_servlet() throws Exception {
        Map<String, String> casos = new LinkedHashMap<>();
        casos.put("linha de requisição de 20 mil caracteres", "GET /api/v1/" + "a".repeat(20_000));
        casos.put("percent-encoding inválido na URL", "GET /api/v1/%zz");
        casos.put("ponto e vírgula na URL (firewall do Spring Security)", "GET /api/v1/x;jsessionid=1");
        casos.put("barra dupla na URL (firewall do Spring Security)", "GET /api/v1//x");
        Map<String, String> extra = new LinkedHashMap<>();
        extra.put("cabeçalho de 20 mil caracteres", "X-Grande: " + "a".repeat(20_000) + "\r\n");

        for (Map.Entry<String, String> caso : casos.entrySet()) {
            String resposta = cru(caso.getValue(), "");
            System.out.println("MEDICAO " + caso.getKey() + " => " + resumo(resposta));
            assertThat(status(resposta)).as(caso.getKey()).isBetween(400, 499);
        }
        for (Map.Entry<String, String> caso : extra.entrySet()) {
            String resposta = cru("GET /api/v1/exemplo", caso.getValue());
            System.out.println("MEDICAO " + caso.getKey() + " => " + resumo(resposta));
            assertThat(status(resposta)).as(caso.getKey()).isBetween(400, 499);
        }
    }
}
