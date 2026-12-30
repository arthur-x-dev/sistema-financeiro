package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** S9 do ADR-0002: a imagem que o Testcontainers sobe é a mesma que o {@code docker-compose.yml} sobe. */
class ImagensSincronizadasTest {

    @Test
    void deve_usar_a_mesma_tag_do_compose_quando_o_testcontainers_sobe_postgres_redis_e_rabbitmq() {
        // dado
        Map<String, Object> servicos = servicosDoCompose();

        // então
        assertThat(imagem(servicos, "postgres")).isEqualTo(Imagens.POSTGRES);
        assertThat(imagem(servicos, "redis")).isEqualTo(Imagens.REDIS);
        assertThat(imagem(servicos, "rabbitmq")).isEqualTo(Imagens.RABBITMQ);
    }

    @Test
    void deve_usar_a_mesma_tag_do_compose_quando_o_testcontainers_sobe_o_mailpit() {
        // prova: M-0011, o e-mail da suíte é o do ambiente de dev · mata: tag divergente
        assertThat(imagem(servicosDoCompose(), "mailpit")).isEqualTo(Imagens.MAILPIT);
    }

    @Test
    void deve_usar_no_simulador_a_mesma_versao_do_wiremock_dos_testes() {
        // prova: M-0063, stub que passa na suíte passa no compose · mata: tag divergente do pom; `latest`; variante que
        // não é a alpine
        Matcher versao = Pattern.compile("<wiremock.version>([^<]+)</wiremock.version>")
                .matcher(Repo.ler(Repo.backend().resolve("pom.xml")));
        assertThat(versao.find()).as("wiremock.version no pom").isTrue();

        assertThat(imagem(servicosDoCompose(), "simulador"))
                .isEqualTo("wiremock/wiremock:" + versao.group(1) + "-alpine");
    }

    @Test
    void deve_fixar_tag_exata_quando_declara_imagem_de_infraestrutura() {
        for (String imagem : new String[] {Imagens.POSTGRES, Imagens.REDIS, Imagens.RABBITMQ, Imagens.MAILPIT}) {
            assertThat(imagem).matches("[a-z/]+:v?\\d+\\.\\d+(\\.\\d+)?(-[a-z]+)*");
            assertThat(imagem).doesNotContain("latest");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> servicosDoCompose() {
        Map<String, Object> compose = new Yaml().load(Repo.ler(Repo.doRepositorio("docker-compose.yml")));
        return (Map<String, Object>) compose.get("services");
    }

    @SuppressWarnings("unchecked")
    private static String imagem(Map<String, Object> servicos, String servico) {
        assertThat(servicos).as("serviço %s do compose", servico).containsKey(servico);
        return String.valueOf(((Map<String, Object>) servicos.get(servico)).get("image"));
    }
}
