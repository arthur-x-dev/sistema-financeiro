package com.fintrack.integrations.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.FintrackApplication;
import com.fintrack.integrations.contrato.AgregadorDeTeste;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.Containers;
import com.fintrack.testsupport.RelogioDeTeste;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** M-0060: a partida da aplicação inteira, pelas variáveis de ambiente como argumentos. */
class EscolhaDoConectorIT {

    private static ConfigurableApplicationContext subir(String perfil, Map<String, Object> variaveis) {
        List<String> argumentos = new ArrayList<>();
        Containers.propriedadesDeConexao().forEach((k, v) -> argumentos.add("--" + k + "=" + v));
        variaveis.forEach((k, v) -> argumentos.add("--" + k + "=" + v));
        argumentos.add("--server.port=0");
        argumentos.add("--management.server.port=0");
        argumentos.add("--fintrack.audit.ip-hmac-key=" + ChavesDeTeste.AUDITORIA_IP_HMAC);
        argumentos.add("--fintrack.app.base-url=http://localhost:8088");
        return new SpringApplicationBuilder(FintrackApplication.class, RelogioDeTeste.class)
                .profiles(perfil)
                .web(WebApplicationType.SERVLET)
                .run(argumentos.toArray(String[]::new));
    }

    @Test
    void deve_subir_como_hoje_quando_nenhuma_variavel_foi_definida() {
        // prova: sem agregador a aplicação sobe · mata: exigir o adaptador ou o cofre na partida
        try (ConfigurableApplicationContext app = subir("test", Map.of())) {
            assertThat(app.getBeanNamesForType(BankConnector.class)).isEmpty();
            assertThat(app.getBeanNamesForType(WebhookVerifier.class)).isEmpty();
        }
    }

    @Test
    void deve_subir_com_o_simulado_quando_ele_e_o_provedor() {
        // prova: o adaptador se registra na aplicação de verdade · mata: configuração fora da varredura
        try (ConfigurableApplicationContext app =
                subir("test", AgregadorDeTeste.variaveis("simulado", "http://localhost:1"))) {
            assertThat(app.getBean(BankConnector.class).provider().value()).isEqualTo("simulado");
            assertThat(app.getBean(WebhookVerifier.class).provider().value()).isEqualTo("simulado");
        }
    }

    @Test
    void deve_falhar_em_prod_com_o_simulado_sem_a_permissao() {
        // prova: o «pronto quando» da fase · mata: trava só fora da aplicação real
        Map<String, Object> variaveis = AgregadorDeTeste.variaveis("simulado", "http://localhost:1");

        assertThatThrownBy(() -> subir("prod", variaveis).close())
                .hasStackTraceContaining("FINTRACK_AGGREGATOR_ALLOW_SIMULATED");
    }
}
