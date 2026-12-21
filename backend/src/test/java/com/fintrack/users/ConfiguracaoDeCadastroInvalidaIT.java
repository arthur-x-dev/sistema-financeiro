package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RelogioDeTeste;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * M-0006: a aplicação NÃO sobe com o modo de cadastro inválido nem com a versão da política em branco. Um erro de
 * digitação em {@code FINTRACK_SIGNUP_MODE} que caísse em "aberto" deixaria o cadastro escancarado em produção; uma versão
 * em branco gravaria consentimento sem política. A mensagem diz o nome da variável. Os contêineres entram por propriedade
 * (fechar um contexto que os tem como bean pararia os singletons da JVM). Cada caso falha SÓ pela propriedade do caso:
 * a chave do HMAC é válida, e o controle prova que a aplicação sobe com os valores certos.
 */
@Tag("seguranca")
class ConfiguracaoDeCadastroInvalidaIT {

    private static List<String> argumentos(String modo, String versao) {
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> argumentos.add("--" + k + "=" + v));
        argumentos.add("--server.port=0");
        argumentos.add("--management.server.port=0");
        argumentos.add("--fintrack.audit.ip-hmac-key=" + ChavesDeTeste.AUDITORIA_IP_HMAC);
        argumentos.add("--fintrack.signup.mode=" + modo);
        argumentos.add("--fintrack.consent.policy-version=" + versao);
        return argumentos;
    }

    private static void subir(List<String> argumentos) {
        new SpringApplicationBuilder(FintrackApplication.class, RelogioDeTeste.class)
                .profiles("test")
                .web(WebApplicationType.SERVLET)
                .run(argumentos.toArray(String[]::new)).close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "aberto", "FIRST_USER", "CLOSED"})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_o_modo_de_cadastro_e_invalido(String modo) {
        assertThatThrownBy(() -> subir(argumentos(modo, "test-politica-v1")))
                .hasStackTraceContaining("FINTRACK_SIGNUP_MODE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_a_versao_da_politica_esta_em_branco(String versao) {
        assertThatThrownBy(() -> subir(argumentos("OPEN", versao)))
                .hasStackTraceContaining("FINTRACK_CONSENT_POLICY_VERSION");
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "FIRST_USER_ONLY"})
    void deve_subir_quando_o_modo_e_um_dos_dois_valores_do_adr(String modo) {
        // controle: sem ele, "falhou" poderia ser outra coisa quebrada na partida
        subir(argumentos(modo, "test-politica-v1"));
        assertThat(modo).isNotBlank();
    }
}
