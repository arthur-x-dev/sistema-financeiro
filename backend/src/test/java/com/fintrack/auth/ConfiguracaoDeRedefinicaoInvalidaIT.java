package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RelogioDeTeste;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** M-0011: a aplicação NÃO sobe sem SMTP, sem base do link ou com o limite zerado, e diz qual variável arrumar. */
@Tag("seguranca")
class ConfiguracaoDeRedefinicaoInvalidaIT {

    @ParameterizedTest
    @CsvSource({
        "fintrack.rate-limit.esqueci-por-hora-por-ip, 0, FINTRACK_FORGOT_LIMIT_PER_IP",
        "fintrack.app.base-url, '', FINTRACK_APP_BASE_URL",
        "spring.mail.host, '', SPRING_MAIL_HOST"})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_a_configuracao_nao_serve(String propriedade, String valor,
            String variavel) {
        // prova: erro de configuração aparece na partida, não no primeiro pedido · mata: subir calada
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> {
            if (!k.equals(propriedade)) {
                argumentos.add("--" + k + "=" + v);
            }
        });
        argumentos.add("--server.port=0");
        argumentos.add("--management.server.port=0");
        argumentos.add("--fintrack.audit.ip-hmac-key=" + ChavesDeTeste.AUDITORIA_IP_HMAC);
        argumentos.add("--" + propriedade + "=" + valor);

        assertThatThrownBy(() -> new SpringApplicationBuilder(FintrackApplication.class, RelogioDeTeste.class)
                .profiles("test")
                .web(WebApplicationType.SERVLET)
                .run(argumentos.toArray(String[]::new)).close())
                .hasStackTraceContaining(variavel);
    }
}
