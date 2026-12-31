package com.fintrack.integrations.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.fintrack.integrations.contrato.AgregadorDeTeste;
import com.fintrack.integrations.contrato.LogsCapturados;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.testsupport.TestClock;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;

/** M-0060, Fase 3 seções 3.3 e 3.4: a escolha do conector e cada partida recusada. */
class EscolhaDoConectorTest {

    private static final String PROVEDOR = "FINTRACK_AGGREGATOR_PROVIDER";
    private static final String PERMITE = "FINTRACK_AGGREGATOR_ALLOW_SIMULATED";
    private static final String ENDERECO = "FINTRACK_AGGREGATOR_BASE_URL";
    private static final String SEGREDO_DO_WEBHOOK = "FINTRACK_WEBHOOK_SECRET_SIMULADO";

    private static Map<String, Object> completas() {
        return AgregadorDeTeste.variaveis("simulado", "http://aggregator:8080");
    }

    private static void partida(Map<String, Object> variaveis, ContextConsumer<AssertableApplicationContext> depois,
            String... outras) {
        List<String> valores = new ArrayList<>(List.of(outras));
        variaveis.forEach((nome, valor) -> valores.add(nome + "=" + valor));
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withBean(Clock.class, TestClock::new)
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(AgregadorDeTeste.Fiacao.class)
                .withPropertyValues(valores.toArray(String[]::new))
                .run(depois);
    }

    private static void semAgregador(AssertableApplicationContext contexto) {
        assertThat(contexto).hasNotFailed();
        assertThat(contexto).doesNotHaveBean(BankConnector.class);
        assertThat(contexto).doesNotHaveBean(WebhookVerifier.class);
    }

    private static void recusada(Map<String, Object> variaveis, String nomeDaVariavel, String... outras) {
        partida(variaveis, contexto -> {
            assertThat(contexto).hasFailed();
            StringWriter erro = new StringWriter();
            contexto.getStartupFailure().printStackTrace(new PrintWriter(erro));
            assertThat(erro.toString()).contains(nomeDaVariavel);
            for (String segredo : List.of("FINTRACK_AGGREGATOR_CLIENT_SECRET", SEGREDO_DO_WEBHOOK,
                    SEGREDO_DO_WEBHOOK + "_PREVIOUS", "FINTRACK_CRYPTO_KEYS", ENDERECO, PROVEDOR)) {
                String valor = String.valueOf(variaveis.getOrDefault(segredo, ""));
                if (valor.length() > 8) {
                    assertThat(erro.toString()).doesNotContain(valor);
                }
            }
        }, outras);
    }

    @Test
    void deve_subir_sem_agregador_quando_nada_foi_definido() {
        // prova: não há padrão · mata: simulado como padrão
        partida(Map.of(), EscolhaDoConectorTest::semAgregador);
        partida(Map.of(), EscolhaDoConectorTest::semAgregador, "spring.profiles.active=prod");
    }

    @Test
    void deve_subir_sem_agregador_quando_o_provedor_esta_vazio_e_o_resto_preenchido() {
        // prova: quem liga é o provedor · mata: ligar por haver endereço ou credencial
        Map<String, Object> variaveis = completas();
        variaveis.put(PROVEDOR, "");
        variaveis.put(PERMITE, "true");

        partida(variaveis, EscolhaDoConectorTest::semAgregador);
    }

    @Test
    void deve_publicar_o_conector_e_o_verificador_do_simulado_e_avisar_no_log() {
        // prova: a escolha e o aviso de partida (3.4, item 4) · mata: bean sem verificador; ligar em silêncio
        try (LogsCapturados logs = new LogsCapturados(Level.INFO)) {
            partida(completas(), contexto -> {
                assertThat(contexto).hasNotFailed();
                assertThat(contexto.getBean(BankConnector.class).provider().value()).isEqualTo("simulado");
                assertThat(contexto.getBean(WebhookVerifier.class).provider().value()).isEqualTo("simulado");
            });

            assertThat(logs.linhas(Level.WARN)).anySatisfy(linha -> assertThat(linha).contains("simulado"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"provedor-test-inexistente", "SIMULADO", "simulado,outro"})
    void deve_recusar_o_provedor_desconhecido(String id) {
        // prova: id desconhecido derruba · mata: desligar em silêncio; comparar sem caixa
        Map<String, Object> variaveis = completas();
        variaveis.put(PROVEDOR, id);

        recusada(variaveis, PROVEDOR);
    }

    @ParameterizedTest
    @ValueSource(strings = {ENDERECO, "FINTRACK_AGGREGATOR_CLIENT_ID", "FINTRACK_AGGREGATOR_CLIENT_SECRET",
        SEGREDO_DO_WEBHOOK, "FINTRACK_CRYPTO_KEYS"})
    void deve_recusar_o_provedor_escolhido_sem_a_variavel(String nome) {
        // prova: cada obrigatória, dita pelo nome · mata: conferir só algumas; subir sem cofre com provedor
        Map<String, Object> variaveis = completas();
        variaveis.put(nome, "");
        if (nome.equals("FINTRACK_CRYPTO_KEYS")) {
            variaveis.put("FINTRACK_CRYPTO_ACTIVE_KEY_ID", "");
        }

        recusada(variaveis, nome);
    }

    @ParameterizedTest
    @ValueSource(strings = {SEGREDO_DO_WEBHOOK, SEGREDO_DO_WEBHOOK + "_PREVIOUS"})
    void deve_exigir_trinta_e_dois_caracteres_no_segredo_do_webhook(String nome) {
        // prova: atual e anterior · mata: aceitar curto; exigir 33
        Map<String, Object> variaveis = completas();
        variaveis.put(nome, AgregadorDeTeste.segredo().substring(0, 31));
        recusada(variaveis, nome);

        variaveis.put(nome, AgregadorDeTeste.segredo().substring(0, 32));
        partida(variaveis, contexto -> assertThat(contexto).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"aggregator:8080", "ftp://aggregator", "/sim", "http://", "http://test:segredo-x@aggregator",
        "http://aggregator/base", "http://aggregator?x=1", "http://aggregator#x"})
    void deve_recusar_o_endereco_fora_da_forma(String endereco) {
        // prova: http(s), com host, sem caminho nem credencial · mata: aceitar qualquer URI
        Map<String, Object> variaveis = completas();
        variaveis.put(ENDERECO, endereco);

        recusada(variaveis, ENDERECO);
    }

    @ParameterizedTest
    @CsvSource({"''", "false", "1", "yes", "sim"})
    void deve_recusar_o_simulado_em_prod_sem_a_permissao(String permissao) {
        // prova: 3.4, item 2 · mata: permitir por padrão; qualquer texto não vazio permite
        Map<String, Object> variaveis = completas();
        variaveis.put(PERMITE, permissao);

        recusada(variaveis, PERMITE, "spring.profiles.active=prod");
    }

    @Test
    void deve_subir_em_prod_com_o_simulado_permitido_e_sem_https() {
        // prova: a permissão explícita, e o http do compose · mata: recusar sempre em prod; exigir https do simulado
        Map<String, Object> variaveis = completas();
        variaveis.put(PERMITE, "true");

        partida(variaveis, contexto -> assertThat(contexto).hasSingleBean(BankConnector.class),
                "spring.profiles.active=prod");
    }

    @Test
    void deve_nao_montar_o_agregador_no_perfil_openapi() {
        // prova: o api:export não pede segredo · mata: validar as variáveis também no perfil openapi
        partida(Map.of(PROVEDOR, "simulado"), EscolhaDoConectorTest::semAgregador, "spring.profiles.active=openapi");
    }
}
