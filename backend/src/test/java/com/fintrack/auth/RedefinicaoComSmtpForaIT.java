package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RelogioDeTeste;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0011: SMTP que aceita a conexão e não responde. O envio está fora da resposta (o 202 chega com o servidor ainda mudo,
 * mesmo com os prazos do SMTP alargados para 60 s aqui), e quando a conexão cai a falha vai à trilha, sem e-mail nem
 * token no log, e a aplicação continua saudável.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "spring.mail.properties.mail.smtp.connectiontimeout=60000",
            "spring.mail.properties.mail.smtp.timeout=60000",
            "spring.mail.properties.mail.smtp.writetimeout=60000"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): SMTP próprio, contexto que não serve a mais ninguém; fora do cache ele devolve o pool
@DirtiesContext
@ExtendWith(OutputCaptureExtension.class)
@Tag("resiliencia")
@Tag("seguranca")
class RedefinicaoComSmtpForaIT {

    private static final List<Socket> PRESOS = new CopyOnWriteArrayList<>();
    private static final ServerSocket SMTP_MUDO = abrir();

    private static ServerSocket abrir() {
        try {
            ServerSocket servidor = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            Thread aceitador = new Thread(() -> {
                try {
                    while (true) {
                        PRESOS.add(servidor.accept());
                    }
                } catch (IOException fechado) {
                    // o teste fechou o servidor
                }
            }, "smtp-mudo");
            aceitador.setDaemon(true);
            aceitador.start();
            return servidor;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void conexoes(DynamicPropertyRegistry registro) {
        Containers.propriedadesDeConexao().forEach((nome, valor) -> {
            if (!nome.startsWith("spring.mail.")) {
                registro.add(nome, () -> valor);
            }
        });
        registro.add("spring.mail.host", () -> "127.0.0.1");
        registro.add("spring.mail.port", SMTP_MUDO::getLocalPort);
    }

    @Value("${local.server.port}")
    int porta;

    @Value("${local.management.port}")
    int gestao;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient cliente = HttpClient.newHttpClient();

    private HttpResponse<String> postar(String caminho, Map<String, Object> corpo, String correlacao) throws Exception {
        return cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho))
                .header("Content-Type", "application/json").header("X-Correlation-Id", correlacao)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(Cadastros.json(corpo))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private List<String> acoes(String correlacao) {
        return jdbc.queryForList("select action from audit_log where correlation_id = ? order by id", String.class,
                correlacao);
    }

    @Test
    void deve_responder_202_com_o_smtp_mudo_e_registrar_a_falha_quando_a_conexao_cai(CapturedOutput saida)
            throws Exception {
        // prova: o tempo e o status da resposta não dependem do SMTP · mata: envio síncrono; 500 com SMTP fora;
        // /actuator/health DOWN; falha sem rastro; e-mail da exceção no log
        String email = Cadastros.emailUnico();
        assertThat(postar(Cadastros.ROTA, Cadastros.corpo(email), UUID.randomUUID().toString()).statusCode())
                .isEqualTo(201);
        String correlacao = UUID.randomUUID().toString();

        HttpResponse<String> r = postar("/api/v1/auth/password/forgot", Map.of("email", email), correlacao);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(202);
        Awaits.PADRAO.until(() -> !PRESOS.isEmpty());
        assertThat(acoes(correlacao)).containsExactly("PASSWORD_RESET_REQUESTED");
        HttpResponse<String> saude = cliente.send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + gestao + "/actuator/health")).timeout(Duration.ofSeconds(10)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(saude.statusCode()).as(saude.body()).isEqualTo(200);

        SMTP_MUDO.close();
        for (Socket preso : PRESOS) {
            preso.close();
        }

        Awaits.PADRAO.until(() -> acoes(correlacao).contains("PASSWORD_RESET_EMAIL_FAILED"));
        assertThat(saida.getAll()).doesNotContain(email).doesNotContain("redefinir-senha#token=");
    }
}
