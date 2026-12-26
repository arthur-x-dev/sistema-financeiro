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

/**
 * M-0010: a aplicação NÃO sobe com limite por IP zero ou negativo (zero fecharia o login para todo mundo, negativo não
 * quer dizer nada). A mensagem diz o nome da variável de ambiente. A subida com valores bons é a de toda a suíte.
 */
@Tag("seguranca")
class ConfiguracaoDeLimiteInvalidaIT {

    @ParameterizedTest
    @CsvSource({
        "fintrack.rate-limit.login-por-minuto-por-ip, 0, FINTRACK_LOGIN_LIMIT_PER_IP",
        "fintrack.rate-limit.login-por-minuto-por-ip, -1, FINTRACK_LOGIN_LIMIT_PER_IP",
        "fintrack.rate-limit.cadastro-por-hora-por-ip, 0, FINTRACK_SIGNUP_LIMIT_PER_IP"})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_o_limite_nao_e_positivo(String propriedade, String valor,
            String variavel) {
        // prova: erro de configuração aparece na partida · mata: aceitar 0 ou negativo
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> argumentos.add("--" + k + "=" + v));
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
