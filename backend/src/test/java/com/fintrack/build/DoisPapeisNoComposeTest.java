package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Decisão D5 e M-0005 no compose (estático; o comportamento do script é de {@code PapelDaAplicacaoIT}, que o executa
 * num Postgres real): dois papéis, a aplicação no restrito e o Flyway no dono, segredo só por {@code ${VAR}}, e os
 * nomes novos de variável no {@code .env.example}. O {@code task up} que gera as senhas é de
 * {@code tests/taskfile/alvos-infra.sh}.
 */
class DoisPapeisNoComposeTest {

    private static Map<String, Map<String, Object>> servicos;

    @SuppressWarnings("unchecked")
    @BeforeAll
    static void ler() {
        Map<String, Object> compose = new Yaml().load(Repo.ler(Repo.doRepositorio("docker-compose.yml")));
        servicos = (Map<String, Map<String, Object>>) compose.get("services");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ambiente(String servico) {
        return (Map<String, Object>) servicos.get(servico).get("environment");
    }

    private static List<Path> scripts() throws IOException {
        Path pasta = Repo.doRepositorio("docker/postgres");
        assertThat(pasta).as("docker/postgres/ com o script de criação do papel").isDirectory();
        try (Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.filter(Files::isRegularFile).toList();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_montar_a_pasta_de_scripts_no_initdb_do_postgres_somente_leitura_quando_o_compose_e_lido() {
        List<Object> volumes = (List<Object>) servicos.get("postgres").get("volumes");
        assertThat(volumes).anySatisfy(v -> assertThat(String.valueOf(v))
                .isEqualTo("./docker/postgres:/docker-entrypoint-initdb.d:ro"));
    }

    @Test
    void deve_passar_a_senha_do_papel_da_aplicacao_ao_postgres_so_por_interpolacao_quando_o_compose_e_lido() {
        assertThat(ambiente("postgres")).containsEntry("POSTGRES_APP_PASSWORD", "${POSTGRES_APP_PASSWORD}");
    }

    @Test
    void deve_ligar_a_aplicacao_ao_papel_restrito_e_o_flyway_ao_dono_quando_o_compose_e_lido() {
        Map<String, Object> app = ambiente("app");
        // a aplicação: papel restrito, senha própria
        assertThat(app).containsEntry("SPRING_DATASOURCE_USERNAME", "fintrack_app")
                .containsEntry("SPRING_DATASOURCE_PASSWORD", "${POSTGRES_APP_PASSWORD}");
        // o Flyway: o dono (POSTGRES_USER), no mesmo banco
        assertThat(String.valueOf(app.get("SPRING_FLYWAY_URL"))).isEqualTo("jdbc:postgresql://postgres:5432/${POSTGRES_DB}");
        assertThat(app).containsEntry("SPRING_FLYWAY_USER", "${POSTGRES_USER}")
                .containsEntry("SPRING_FLYWAY_PASSWORD", "${POSTGRES_PASSWORD}");
    }

    @Test
    void deve_entregar_a_chave_do_hmac_do_ip_so_por_interpolacao_quando_o_compose_e_lido() {
        assertThat(ambiente("app")).containsEntry("FINTRACK_AUDIT_IP_HMAC_KEY", "${FINTRACK_AUDIT_IP_HMAC_KEY}");
    }

    @Test
    void deve_listar_so_os_nomes_novos_no_env_example_quando_o_arquivo_e_lido() {
        String exemplo = Repo.ler(Repo.doRepositorio(".env.example"));
        assertThat(exemplo.lines().toList()).contains("POSTGRES_APP_PASSWORD=", "FINTRACK_AUDIT_IP_HMAC_KEY=");
    }

    @Test
    void deve_criar_o_papel_pela_senha_do_ambiente_e_sem_poder_extra_quando_o_script_e_lido() throws IOException {
        Pattern senhaLiteral = Pattern.compile("(?i)password\\s+'[A-Za-z0-9]");
        Pattern poderExtra = Pattern.compile("(?i)\\b(superuser|createdb|createrole|replication|bypassrls)\\b");
        assertThat(scripts()).isNotEmpty();
        for (Path script : scripts()) {
            String texto = Files.readString(script);
            assertThat(texto).as("%s", script).contains("POSTGRES_APP_PASSWORD").contains("fintrack_app");
            assertThat(senhaLiteral.matcher(texto).find()).as("senha literal em %s", script).isFalse();
            assertThat(poderExtra.matcher(texto.replaceAll("(?m)^\\s*#.*$", "")).find())
                    .as("poder extra para o papel em %s", script).isFalse();
        }
    }

    @Test
    void deve_ter_sintaxe_de_shell_valida_quando_o_script_do_postgres_e_sh() throws Exception {
        for (Path script : scripts()) {
            if (script.getFileName().toString().endsWith(".sh")) {
                Process p = new ProcessBuilder("bash", "-n", script.toString()).redirectErrorStream(true).start();
                String saida = new String(p.getInputStream().readAllBytes());
                assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
                assertThat(p.exitValue()).as("bash -n %s: %s", script, saida).isZero();
            }
        }
    }

    @Test
    void deve_migrar_o_task_db_migrate_com_o_dono_e_nao_com_o_papel_da_aplicacao_quando_o_pom_e_lido() {
        // o papel da aplicação não cria tabela: o db:migrate local usa a mesma conexão do dono que o compose dá ao Flyway
        String pom = Repo.ler(Repo.backend().resolve("pom.xml"));
        int inicio = pom.indexOf("<artifactId>flyway-maven-plugin</artifactId>");
        assertThat(inicio).as("flyway-maven-plugin no pom").isPositive();
        String plugin = pom.substring(inicio, pom.indexOf("</plugin>", inicio));
        assertThat(plugin).contains("<url>${env.SPRING_FLYWAY_URL}</url>")
                .contains("<user>${env.SPRING_FLYWAY_USER}</user>")
                .contains("<password>${env.SPRING_FLYWAY_PASSWORD}</password>")
                .doesNotContain("SPRING_DATASOURCE");
    }
}
