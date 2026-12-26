package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/** M-0011, a configuração estática do e-mail e do link: o que cada perfil promete, lido dos arquivos. */
@Tag("seguranca")
class RedefinicaoConfiguracaoTest {

    private static Map<String, String> propriedades(String arquivo) {
        Map<String, String> planas = new LinkedHashMap<>();
        achatar("", new Yaml().load(Repo.ler(Repo.backend().resolve("src/main/resources/" + arquivo))), planas);
        return planas;
    }

    private static void achatar(String prefixo, Object no, Map<String, String> destino) {
        if (no instanceof Map<?, ?> mapa) {
            mapa.forEach((k, v) -> achatar(prefixo.isEmpty() ? String.valueOf(k) : prefixo + "." + k, v, destino));
        } else {
            destino.put(prefixo, String.valueOf(no));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"connectiontimeout", "timeout", "writetimeout"})
    void deve_limitar_cada_espera_do_smtp_quando_le_o_application_yml(String espera) {
        // prova: SMTP pendurado não prende as threads de envio para sempre · mata: o padrão do JavaMail (infinito)
        String valor = propriedades("application.yml").get("spring.mail.properties.mail.smtp." + espera);

        assertThat(valor).as(espera).isNotNull().matches("[1-9]\\d{2,4}");
    }

    @Test
    void deve_manter_o_smtp_fora_da_saude_quando_le_o_application_yml() {
        // prova: SMTP fora não marca o app como doente · mata: o indicador de e-mail ligado por padrão
        assertThat(propriedades("application.yml")).containsEntry("management.health.mail.enabled", "false");
    }

    @Test
    void deve_montar_o_link_de_uma_variavel_com_padrao_so_fora_de_producao() {
        // prova: em prod falta de configuração derruba a partida, em vez de mandar link para localhost · mata: padrão
        // herdado pelo perfil prod
        assertThat(propriedades("application.yml"))
                .containsEntry("fintrack.app.base-url", "${FINTRACK_APP_BASE_URL:http://localhost:8088}");
        assertThat(propriedades("application-prod.yml"))
                .containsEntry("fintrack.app.base-url", "${FINTRACK_APP_BASE_URL:}")
                .containsEntry("spring.mail.host", "${SPRING_MAIL_HOST:}");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_dar_a_base_do_link_ao_app_do_compose_e_listar_o_nome_no_env_example() {
        // prova: o compose roda em prod e precisa da variável · mata: task up que não sobe; nome com valor no exemplo
        Map<String, Object> compose = new Yaml().load(Repo.ler(Repo.doRepositorio("docker-compose.yml")));
        Map<String, Object> app = (Map<String, Object>) ((Map<String, Object>) compose.get("services")).get("app");

        assertThat((Map<String, Object>) app.get("environment"))
                .containsEntry("FINTRACK_APP_BASE_URL", "${FINTRACK_APP_BASE_URL:-http://localhost:8088}")
                .containsEntry("SPRING_MAIL_HOST", "mailpit");
        List<String> linhas = Repo.ler(Repo.doRepositorio(".env.example")).lines().toList();
        assertThat(linhas).contains("FINTRACK_APP_BASE_URL=");
    }

    @Test
    void deve_usar_o_starter_de_email_do_spring_quando_le_o_pom() {
        // prova: SMTP pela biblioteca do Boot · mata: cliente SMTP próprio
        assertThat(Repo.ler(Repo.backend().resolve("pom.xml")))
                .contains("<artifactId>spring-boot-starter-mail</artifactId>");
    }
}
