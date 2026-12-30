package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * O {@code docker-compose.yml} que a Fase 0 promete (ADR-0001 seções 1 e 6 e mudança M10 do ADR-0002): os sete
 * serviços, Mailpit no lugar do MailHog, volume persistente do Postgres, imagens com tag exata e nenhum segredo
 * em literal. O comportamento (tudo sobe e responde) é do {@code tests/smoke/smoke.sh}.
 */
class ComposeEstaticoTest {

    private static Map<String, Object> compose;
    private static Map<String, Map<String, Object>> servicos;

    @SuppressWarnings("unchecked")
    @BeforeAll
    static void ler() {
        compose = new Yaml().load(Repo.ler(Repo.doRepositorio("docker-compose.yml")));
        servicos = (Map<String, Map<String, Object>>) compose.get("services");
    }

    @Test
    void deve_subir_os_sete_servicos_do_adr_quando_o_compose_e_lido() {
        assertThat(servicos.keySet()).containsExactlyInAnyOrder(
                "app", "postgres", "redis", "rabbitmq", "prometheus", "grafana", "mailpit");
    }

    @Test
    void deve_usar_mailpit_e_nao_mailhog_quando_o_servico_de_email_de_dev_e_declarado() {
        // mudança M10 do ADR-0002
        assertThat(servicos).doesNotContainKey("mailhog");
        assertThat(String.valueOf(servicos.get("mailpit").get("image"))).contains("mailpit");
        assertThat(Repo.ler(Repo.doRepositorio("docker-compose.yml")).toLowerCase(Locale.ROOT)).doesNotContain("mailhog");
    }

    @Test
    void deve_fixar_tag_exata_e_nunca_latest_quando_o_servico_usa_imagem_pronta() {
        servicos.forEach((nome, servico) -> {
            if (servico.containsKey("image")) {
                String imagem = String.valueOf(servico.get("image"));
                assertThat(imagem).as("imagem de %s", nome).contains(":").doesNotContain(":latest").doesNotEndWith(":");
            }
        });
    }

    @Test
    void deve_construir_o_app_a_partir_do_dockerfile_do_backend_quando_o_servico_app_e_declarado() {
        assertThat(servicos.get("app")).containsKey("build");
        assertThat(String.valueOf(servicos.get("app").get("build"))).contains("backend");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_persistir_o_postgres_em_volume_nomeado_quando_o_servico_e_declarado() {
        // pedido: "volumes persistentes para o Postgres"
        List<Object> volumes = (List<Object>) servicos.get("postgres").get("volumes");
        assertThat(volumes).isNotNull().anySatisfy(v -> {
            String s = String.valueOf(v);
            assertThat(s).contains("/var/lib/postgresql");
            assertThat(s).doesNotStartWith("./").doesNotStartWith("/");
        });
        assertThat((Map<String, Object>) compose.get("volumes")).isNotEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_ter_healthcheck_nos_servicos_dos_quais_o_up_wait_depende_quando_o_compose_e_lido() {
        // `docker compose up --wait` só espera quem declara healthcheck
        for (String nome : Set.of("app", "postgres", "redis", "rabbitmq")) {
            assertThat(servicos.get(nome)).as("healthcheck de %s", nome).containsKey("healthcheck");
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_receber_segredo_so_por_interpolacao_ou_arquivo_quando_o_servico_define_ambiente() {
        // ADR-0001: segredo nunca em literal, nem no compose
        servicos.forEach((nome, servico) -> {
            Object ambiente = servico.get("environment");
            Map<String, Object> vars = new java.util.LinkedHashMap<>();
            if (ambiente instanceof Map<?, ?> m) {
                m.forEach((k, v) -> vars.put(String.valueOf(k), v));
            } else if (ambiente instanceof List<?> l) {
                for (Object item : l) {
                    String[] kv = String.valueOf(item).split("=", 2);
                    vars.put(kv[0], kv.length > 1 ? kv[1] : null);
                }
            }
            vars.forEach((chave, valor) -> {
                String k = chave.toUpperCase(Locale.ROOT);
                boolean sensivel = k.contains("PASSWORD") || k.contains("SECRET") || k.contains("PRIVATE_KEY")
                        || k.contains("TOKEN") || k.endsWith("_KEY");
                if (sensivel && !k.endsWith("_FILE") && valor != null && !String.valueOf(valor).isBlank()) {
                    assertThat(String.valueOf(valor)).as("%s.%s", nome, chave).startsWith("${");
                }
            });
        });
    }

    // ---- M-0057: o volume dos anexos no contêiner não-root -------------------------------------------------------

    private static String pastaDosAnexos() {
        Object ambiente = servicos.get("app").get("environment");
        Object pasta = ((Map<?, ?>) ambiente).get("FINTRACK_ATTACHMENTS_DIR");
        assertThat(pasta).as("FINTRACK_ATTACHMENTS_DIR do app").isNotNull();
        assertThat(String.valueOf(pasta)).startsWith("/").doesNotContain("$");
        return String.valueOf(pasta);
    }

    @Test
    void deve_guardar_os_anexos_em_volume_nomeado_quando_o_app_e_declarado() {
        // prova: recriar o contêiner não perde comprovante · mata: sem volume; bind no repositório; caminho diferente
        String pasta = pastaDosAnexos();
        List<?> volumes = (List<?>) servicos.get("app").get("volumes");
        assertThat(volumes).isNotNull().anySatisfy(v -> {
            String[] par = String.valueOf(v).split(":");
            assertThat(par).hasSize(2);
            assertThat(par[1]).isEqualTo(pasta);
            assertThat((Map<?, ?>) compose.get("volumes")).extracting(m -> m.containsKey(par[0])).isEqualTo(true);
        });
    }

    @Test
    void deve_criar_a_pasta_dos_anexos_na_imagem_com_o_dono_nao_root() {
        // prova: o volume nomeado nasce com o dono do que a imagem tem ali · mata: pasta ausente (volume de root e todo
        // envio em 503); sem --chown
        String dockerfile = Repo.ler(Repo.backend().resolve("Dockerfile"));
        assertThat(dockerfile).containsPattern("(?m)^COPY [^\\n]*--chown=nonroot:nonroot [^\\n]* "
                + java.util.regex.Pattern.quote(pastaDosAnexos()) + "/?\\s*$");
    }
}
