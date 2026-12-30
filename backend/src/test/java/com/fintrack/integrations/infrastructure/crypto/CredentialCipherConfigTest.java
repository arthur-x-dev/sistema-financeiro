package com.fintrack.integrations.infrastructure.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.testsupport.Repo;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0059, decisão do cofre na partida: sem nenhuma das duas variáveis a aplicação sobe sem cofre; com alguma, as duas
 * têm de valer, com ou sem agregador. Exigir o cofre quando há provedor é da M-0060.
 */
class CredentialCipherConfigTest {

    private static final String CHAVES = "fintrack.integrations.crypto.keys=";
    private static final String ATIVA = "fintrack.integrations.crypto.active-key-id=";

    private final ApplicationContextRunner partida =
            new ApplicationContextRunner().withUserConfiguration(CredentialCipherConfig.class);

    @Test
    void deve_ser_configuracao_varrida_pela_aplicacao() {
        // prova: a partida de verdade passa por aqui · mata: classe sem @Configuration (o cofre nunca valida)
        assertThat(CredentialCipherConfig.class).hasAnnotation(Configuration.class);
    }

    @Test
    void deve_subir_sem_cofre_quando_nada_foi_configurado() {
        // prova: `task up` e `task api:export` seguem sem chave · mata: exigir a chave sempre; chave padrão no código
        partida.withPropertyValues(CHAVES, ATIVA).run(contexto -> {
            assertThat(contexto).hasNotFailed();
            assertThat(contexto.getBeanProvider(CredentialCipher.class).getIfAvailable()).isNull();
        });
    }

    @Test
    void deve_publicar_o_cofre_quando_as_duas_variaveis_valem() {
        // prova: o cofre nasce da configuração · mata: bean ausente; propriedade lida com outro nome
        partida.withPropertyValues(CHAVES + "k1:" + ChavesDeCifra.nova(), ATIVA + "k1").run(contexto -> {
            assertThat(contexto).hasNotFailed();
            assertThat(contexto).hasSingleBean(CredentialCipher.class);
        });
    }

    @Test
    void deve_derrubar_a_partida_quando_o_que_foi_configurado_nao_vale_mesmo_sem_agregador() {
        // prova: erro de configuração aparece na partida · mata: só uma variável tratada como «desligado»; erro
        // engolido; valor da chave no erro
        String chave = ChavesDeCifra.nova();
        String curta = ChavesDeCifra.base64(ChavesDeCifra.bytes(16));
        for (String[] caso : new String[][] {{"k1:" + chave, ""}, {"", "k1"}, {"k1:" + curta, "k1"},
                {"k1:" + chave, "k2"}}) {
            partida.withPropertyValues(CHAVES + caso[0], ATIVA + caso[1]).run(contexto -> {
                assertThat(contexto).hasFailed();
                StringWriter erro = new StringWriter();
                contexto.getStartupFailure().printStackTrace(new PrintWriter(erro));
                assertThat(erro.toString()).contains("FINTRACK_CRYPTO_").doesNotContain(chave, curta);
            });
        }
    }

    @Test
    void deve_ler_as_chaves_so_das_variaveis_de_ambiente() {
        // prova: o nome do ADR, sem valor padrão · mata: variável com outro nome; padrão preenchido no application.yml
        Map<String, Object> yml = new Yaml().load(Repo.ler(Repo.backend().resolve("src/main/resources/application.yml")));
        Object cofre = dentro(dentro(dentro(yml, "fintrack"), "integrations"), "crypto");

        assertThat(dentro(cofre, "keys")).isEqualTo("${FINTRACK_CRYPTO_KEYS:}");
        assertThat(dentro(cofre, "active-key-id")).isEqualTo("${FINTRACK_CRYPTO_ACTIVE_KEY_ID:}");
    }

    private static Object dentro(Object no, String chave) {
        assertThat(no).as("bloco que contém %s no application.yml", chave).isInstanceOf(Map.class);
        return ((Map<?, ?>) no).get(chave);
    }
}
