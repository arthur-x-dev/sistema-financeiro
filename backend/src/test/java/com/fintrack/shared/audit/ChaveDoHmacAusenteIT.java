package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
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
 * M-0005: a aplicação NÃO sobe sem a chave do HMAC do IP (ou com chave curta). Sem a falha na partida, um ambiente
 * esquecido gravaria hashes com chave vazia, que qualquer um refaz com a tabela na mão (ADR-0001 seção 8: "IP só como
 * hash"). A mensagem diz o nome da variável de ambiente que falta. Os contêineres entram por propriedades, não como
 * beans: fechar um contexto que os tem como bean pararia os singletons da JVM e quebraria as demais {@code *IT}.
 */
@Tag("seguranca")
class ChaveDoHmacAusenteIT {

    @ParameterizedTest
    @ValueSource(strings = {"", "test-chave-curta"})
    void deve_falhar_na_partida_dizendo_a_variavel_quando_a_chave_do_hmac_esta_vazia_ou_curta(String chave) {
        // argumentos de linha de comando: precedência sobre application.yml (as propriedades "padrão" do builder perdem)
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> argumentos.add("--" + k + "=" + v));
        argumentos.add("--server.port=0");
        argumentos.add("--management.server.port=0");
        argumentos.add("--fintrack.audit.ip-hmac-key=" + chave);

        assertThatThrownBy(() -> new SpringApplicationBuilder(FintrackApplication.class, RelogioDeTeste.class)
                .profiles("test")
                .web(WebApplicationType.SERVLET)
                .run(argumentos.toArray(String[]::new)).close())
                .hasStackTraceContaining("FINTRACK_AUDIT_IP_HMAC_KEY");
    }
}
