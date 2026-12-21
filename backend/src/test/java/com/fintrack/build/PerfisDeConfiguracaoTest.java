package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * O que a configuração de cada perfil ({@code dev}, {@code test}, {@code prod}) promete, lido de
 * {@code application.yml} + {@code application-<perfil>.yml} (ou {@code .properties}) de {@code src/main/resources}:
 * ADR-0001 seção 2 (ddl-auto=validate, clean desligado, segredo só por ambiente) e seção 4 (gestão em porta
 * separada, Swagger só em dev/test).
 */
class PerfisDeConfiguracaoTest {

    private static final Set<String> EXPOSICAO_PERMITIDA = Set.of("health", "prometheus", "info");

    private static Map<String, String> efetiva(String perfil) throws IOException {
        Path recursos = Repo.backend().resolve("src/main/resources");
        Map<String, String> efetiva = new TreeMap<>();
        boolean achou = false;
        for (String nome : List.of("application", "application-" + perfil)) {
            Map<String, String> arquivo = carregar(recursos, nome);
            achou |= !arquivo.isEmpty();
            efetiva.putAll(arquivo);
        }
        assertThat(achou).as("application.yml/.properties em %s", recursos).isTrue();
        return efetiva;
    }

    private static Map<String, String> carregar(Path pasta, String nome) throws IOException {
        Map<String, String> plano = new TreeMap<>();
        for (String ext : List.of("yml", "yaml")) {
            Path arquivo = pasta.resolve(nome + "." + ext);
            if (Files.isRegularFile(arquivo)) {
                for (Object doc : new Yaml().loadAll(Files.readString(arquivo))) {
                    achatar("", doc, plano);
                }
            }
        }
        Path props = pasta.resolve(nome + ".properties");
        if (Files.isRegularFile(props)) {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(props)) {
                p.load(in);
            }
            p.forEach((k, v) -> plano.put(String.valueOf(k), String.valueOf(v)));
        }
        return plano;
    }

    private static void achatar(String prefixo, Object no, Map<String, String> saida) {
        if (no instanceof Map<?, ?> m) {
            m.forEach((k, v) -> achatar(prefixo.isEmpty() ? String.valueOf(k) : prefixo + "." + k, v, saida));
        } else if (no instanceof List<?> l) {
            for (int i = 0; i < l.size(); i++) {
                achatar(prefixo + "[" + i + "]", l.get(i), saida);
            }
        } else if (no != null) {
            saida.put(prefixo, String.valueOf(no));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_validar_o_esquema_e_nunca_atualizar_quando_o_perfil_configura_o_hibernate(String perfil) throws IOException {
        assertThat(efetiva(perfil)).containsEntry("spring.jpa.hibernate.ddl-auto", "validate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_manter_o_flyway_clean_desligado_quando_o_perfil_configura_o_flyway(String perfil) throws IOException {
        assertThat(efetiva(perfil)).containsEntry("spring.flyway.clean-disabled", "true");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_separar_a_porta_de_gestao_da_porta_da_aplicacao_quando_o_perfil_configura_o_actuator(String perfil)
            throws IOException {
        Map<String, String> c = efetiva(perfil);
        assertThat(c).containsKey("management.server.port");
        assertThat(c.get("management.server.port")).isNotEqualTo(c.getOrDefault("server.port", "8080"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_expor_so_health_prometheus_e_info_quando_o_perfil_configura_a_exposicao_web(String perfil)
            throws IOException {
        String exposicao = efetiva(perfil).get("management.endpoints.web.exposure.include");
        assertThat(exposicao).as("management.endpoints.web.exposure.include").isNotBlank();
        for (String endpoint : exposicao.split("\\s*,\\s*")) {
            assertThat(EXPOSICAO_PERMITIDA).contains(endpoint.trim());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test"})
    void deve_manter_o_swagger_ligado_quando_o_perfil_e_dev_ou_test(String perfil) throws IOException {
        Map<String, String> c = efetiva(perfil);
        assertThat(c.getOrDefault("springdoc.api-docs.enabled", "true")).isEqualTo("true");
        assertThat(c.getOrDefault("springdoc.swagger-ui.enabled", "true")).isEqualTo("true");
    }

    @org.junit.jupiter.api.Test
    void deve_desligar_o_swagger_e_o_api_docs_quando_o_perfil_e_prod() throws IOException {
        Map<String, String> c = efetiva("prod");
        assertThat(c).containsEntry("springdoc.api-docs.enabled", "false").containsEntry("springdoc.swagger-ui.enabled", "false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_deixar_segredo_so_para_o_ambiente_quando_o_perfil_define_credenciais(String perfil) throws IOException {
        // ADR-0001: segredo nunca em literal. Valor vazio ou ${VAR} passa; texto fixo, não.
        List<String> literais = new ArrayList<>();
        efetiva(perfil).forEach((chave, valor) -> {
            String k = chave.toLowerCase(Locale.ROOT);
            boolean sensivel = k.contains("password") || k.contains("secret") || k.contains("private-key")
                    || k.endsWith(".token") || k.contains("credentials");
            if (sensivel && !valor.isBlank() && !valor.startsWith("${")) {
                literais.add(chave);
            }
        });
        assertThat(literais).as("chaves sensíveis com valor literal em %s", perfil).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_ler_a_chave_do_hmac_do_ip_so_da_variavel_de_ambiente_quando_o_perfil_configura_a_auditoria(String perfil)
            throws IOException {
        // M-0005: sem valor padrão (chave vazia derruba a partida) e nunca em literal
        assertThat(efetiva(perfil)).containsEntry("fintrack.audit.ip-hmac-key", "${FINTRACK_AUDIT_IP_HMAC_KEY:}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_deixar_o_flyway_sem_url_fixa_quando_o_perfil_usa_o_datasource_da_aplicacao(String perfil) throws IOException {
        // D5: o dono do Flyway vem de SPRING_FLYWAY_URL/USER/PASSWORD no ambiente. Uma URL padrão no yml sobrescreveria a
        // conexão que o Testcontainers injeta (@ServiceConnection) e mandaria todo *IT para localhost:5432.
        assertThat(efetiva(perfil)).doesNotContainKey("spring.flyway.url");
    }
}
