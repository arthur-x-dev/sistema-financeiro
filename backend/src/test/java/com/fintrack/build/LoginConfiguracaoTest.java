package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0007, a configuração estática do login: a chave do JWT só por variável de ambiente e sem padrão, e o compose que o
 * {@code task smoke} sobe com cadastro aberto (P10 da M-0006). O {@code task up} que gera a chave é de
 * {@code tests/taskfile/alvos-infra.sh}.
 */
class LoginConfiguracaoTest {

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
    void deve_ler_a_chave_e_o_kid_so_do_ambiente_e_sem_padrao_quando_le_o_application_yml() {
        // prova: nenhuma chave no repositório · mata: valor padrão depois dos dois-pontos; literal
        Map<String, Object> jwt = no(no(yaml(Repo.backend().resolve("src/main/resources/application.yml")),
                "fintrack"), "jwt");

        assertThat(jwt).containsEntry("private-key", "${FINTRACK_JWT_PRIVATE_KEY:}")
                .containsEntry("key-id", "${FINTRACK_JWT_KEY_ID:}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod", "openapi"})
    void deve_deixar_a_chave_so_no_application_yml_comum_quando_le_o_perfil(String perfil) {
        // prova: nenhum perfil troca a origem da chave · mata: chave fixa por perfil
        String texto = Repo.ler(Repo.backend().resolve("src/main/resources/application-" + perfil + ".yml"));

        assertThat(texto).doesNotContain("private-key").doesNotContain("key-id");
    }

    @Test
    void deve_entregar_a_chave_por_interpolacao_e_abrir_o_cadastro_quando_le_o_compose() {
        // prova: o app do compose sobe e o smoke consegue se cadastrar · mata: variável faltando; modo FIRST_USER_ONLY
        Map<String, Object> ambiente = no(no(no(yaml(Repo.doRepositorio("docker-compose.yml")), "services"), "app"),
                "environment");

        assertThat(ambiente)
                .containsEntry("FINTRACK_JWT_PRIVATE_KEY", "${FINTRACK_JWT_PRIVATE_KEY}")
                .containsEntry("FINTRACK_JWT_KEY_ID", "${FINTRACK_JWT_KEY_ID}")
                .containsEntry("FINTRACK_SIGNUP_MODE", "${FINTRACK_SIGNUP_MODE:-OPEN}");
    }

    @Test
    void deve_listar_so_os_nomes_das_variaveis_novas_quando_le_o_env_example() {
        // prova: quem monta o .env sabe o que falta, sem valor · mata: nome ausente ou com valor
        List<String> linhas = Repo.ler(Repo.doRepositorio(".env.example")).lines().toList();

        assertThat(linhas).contains("FINTRACK_JWT_PRIVATE_KEY=", "FINTRACK_JWT_KEY_ID=");
    }
}
