package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RelogioDeTeste;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * M-0007: a aplicação NÃO sobe sem a chave do JWT ou sem o {@code kid}, e a mensagem diz o nome da variável (não há
 * chave padrão nem chave efêmera). Contêineres por propriedade; cada caso falha só pela propriedade do caso, e o
 * controle prova que a aplicação sobe com a chave da suíte.
 */
@Tag("seguranca")
class ChaveDoJwtInvalidaIT {

    private static List<String> argumentos(String... extras) {
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> argumentos.add("--" + k + "=" + v));
        argumentos.add("--server.port=0");
        argumentos.add("--management.server.port=0");
        argumentos.add("--fintrack.audit.ip-hmac-key=" + ChavesDeTeste.AUDITORIA_IP_HMAC);
        argumentos.addAll(List.of(extras));
        return argumentos;
    }

    private static void subir(List<String> argumentos) {
        new SpringApplicationBuilder(FintrackApplication.class, RelogioDeTeste.class)
                .profiles("test")
                .web(WebApplicationType.SERVLET)
                .run(argumentos.toArray(String[]::new)).close();
    }

    @ParameterizedTest
    @CsvSource({
        "fintrack.jwt.private-key, '', FINTRACK_JWT_PRIVATE_KEY",
        "fintrack.jwt.private-key, test-nao-e-uma-chave, FINTRACK_JWT_PRIVATE_KEY",
        "fintrack.jwt.key-id, '', FINTRACK_JWT_KEY_ID"})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_a_chave_ou_o_kid_nao_servem(String propriedade,
            String valor, String variavel) {
        // prova: falha fechada na partida · mata: padrão no application.yml; chave gerada quando falta
        assertThatThrownBy(() -> subir(argumentos("--" + propriedade + "=" + valor)))
                .hasStackTraceContaining(variavel);
    }

    @Test
    void deve_subir_quando_a_chave_da_suite_esta_configurada() {
        // controle: sem ele, a falha acima poderia ser outra coisa quebrada na partida
        subir(argumentos());
    }
}
