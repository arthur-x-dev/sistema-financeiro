package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0010, a configuração estática do limite: o padrão de produção (30 logins por minuto e 10 cadastros por hora por IP,
 * D6) está no {@code application.yml} e nenhum perfil o afrouxa; o compose repassa as variáveis com o mesmo padrão; o
 * Bucket4j tem a versão numa propriedade.
 */
@Tag("seguranca")
class LimiteConfiguracaoTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> no(Object pai, String chave) {
        Object filho = ((Map<String, Object>) pai).get(chave);
        assertThat(filho).as("chave %s", chave).isInstanceOf(Map.class);
        return (Map<String, Object>) filho;
    }

    private static Map<String, Object> yaml(java.nio.file.Path arquivo) {
        return new Yaml().load(Repo.ler(arquivo));
    }

    @Test
    void deve_trazer_o_padrao_de_producao_com_sobrescrita_por_ambiente_quando_le_o_application_yml() {
        // prova: D6 · mata: outro número; literal sem variável (o Playwright da M-0021 não conseguiria subir o teto)
        Map<String, Object> limites = no(no(yaml(Repo.backend().resolve("src/main/resources/application.yml")),
                "fintrack"), "rate-limit");

        assertThat(limites)
                .containsEntry("login-por-minuto-por-ip", "${FINTRACK_LOGIN_LIMIT_PER_IP:30}")
                .containsEntry("cadastro-por-hora-por-ip", "${FINTRACK_SIGNUP_LIMIT_PER_IP:10}")
                .containsEntry("esqueci-por-hora-por-ip", "${FINTRACK_FORGOT_LIMIT_PER_IP:10}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod", "openapi"})
    void deve_deixar_o_limite_so_no_application_yml_comum_quando_le_o_perfil(String perfil) {
        // prova: nenhum perfil afrouxa o limite · mata: teto alto no application-test.yml ou no de prod
        String texto = Repo.ler(Repo.backend().resolve("src/main/resources/application-" + perfil + ".yml"));

        assertThat(texto).doesNotContain("rate-limit");
    }

    @Test
    void deve_repassar_as_variaveis_com_o_padrao_de_producao_quando_le_o_compose() {
        // prova: o compose não afrouxa e deixa subir o teto por .env · mata: teto alto fixo; variável ausente;
        // interpolação sem padrão (variável vazia derrubaria a partida)
        Map<String, Object> ambiente = no(no(no(yaml(Repo.doRepositorio("docker-compose.yml")), "services"), "app"),
                "environment");

        assertThat(ambiente)
                .containsEntry("FINTRACK_LOGIN_LIMIT_PER_IP", "${FINTRACK_LOGIN_LIMIT_PER_IP:-30}")
                .containsEntry("FINTRACK_SIGNUP_LIMIT_PER_IP", "${FINTRACK_SIGNUP_LIMIT_PER_IP:-10}")
                .containsEntry("FINTRACK_FORGOT_LIMIT_PER_IP", "${FINTRACK_FORGOT_LIMIT_PER_IP:-10}");
    }

    @Test
    void deve_listar_os_nomes_das_variaveis_sem_valor_quando_le_o_env_example() {
        // prova: quem monta o .env sabe que pode subir o teto · mata: nome ausente ou com valor
        List<String> linhas = Repo.ler(Repo.doRepositorio(".env.example")).lines().toList();

        assertThat(linhas).contains("FINTRACK_LOGIN_LIMIT_PER_IP=", "FINTRACK_SIGNUP_LIMIT_PER_IP=",
                "FINTRACK_FORGOT_LIMIT_PER_IP=");
    }

    @Test
    void deve_usar_o_bucket4j_com_redis_e_a_versao_numa_propriedade_quando_le_o_pom() {
        // prova: ADR-0001 (Bucket4j com Redis/Lettuce) e a convenção <x.version> · mata: token bucket próprio; versão solta;
        // core e lettuce em versões diferentes
        String pom = Repo.ler(Repo.backend().resolve("pom.xml"));

        assertThat(pom).contains("<bucket4j.version>")
                .containsPattern("<artifactId>bucket4j_jdk17-core</artifactId>\\s*<version>\\$\\{bucket4j.version}</version>")
                .containsPattern(
                        "<artifactId>bucket4j_jdk17-lettuce</artifactId>\\s*<version>\\$\\{bucket4j.version}</version>");
    }
}
