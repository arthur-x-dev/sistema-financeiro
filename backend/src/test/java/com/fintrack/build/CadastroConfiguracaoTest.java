package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0006, o que a configuração dos perfis promete sobre o cadastro (decisões D1 e D3 do Arthur, 2026-12-20):
 * {@code FINTRACK_SIGNUP_MODE} é {@code OPEN} em dev e test e {@code FIRST_USER_ONLY} em prod (o padrão do perfil que
 * vai ao ar fecha o cadastro sozinho), e a versão da política de consentimento vem de
 * {@code FINTRACK_CONSENT_POLICY_VERSION}, com um padrão não vazio. Lido de {@code application.yml} +
 * {@code application-<perfil>.yml}; a partida com valor inválido é provada em {@code ConfiguracaoDeCadastroInvalidaIT}.
 */
@Tag("seguranca")
class CadastroConfiguracaoTest {

    private static final Pattern VERSAO = Pattern.compile("^\\$\\{FINTRACK_CONSENT_POLICY_VERSION:[^}\\s]+}$");

    private static Map<String, String> efetiva(String perfil) throws IOException {
        Path recursos = Repo.backend().resolve("src/main/resources");
        Map<String, String> efetiva = new TreeMap<>();
        for (String nome : List.of("application", "application-" + perfil)) {
            Path arquivo = recursos.resolve(nome + ".yml");
            if (Files.isRegularFile(arquivo)) {
                for (Object doc : new Yaml().loadAll(Files.readString(arquivo))) {
                    achatar("", doc, efetiva);
                }
            }
        }
        return efetiva;
    }

    private static void achatar(String prefixo, Object no, Map<String, String> saida) {
        if (no instanceof Map<?, ?> m) {
            m.forEach((k, v) -> achatar(prefixo.isEmpty() ? String.valueOf(k) : prefixo + "." + k, v, saida));
        } else if (no != null) {
            saida.put(prefixo, String.valueOf(no));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test"})
    void deve_deixar_o_cadastro_aberto_por_padrao_quando_o_perfil_e_dev_ou_test(String perfil) throws IOException {
        assertThat(efetiva(perfil)).containsEntry("fintrack.signup.mode", "${FINTRACK_SIGNUP_MODE:OPEN}");
    }

    @Test
    void deve_fechar_o_cadastro_depois_do_primeiro_usuario_por_padrao_quando_o_perfil_e_prod() throws IOException {
        assertThat(efetiva("prod")).containsEntry("fintrack.signup.mode", "${FINTRACK_SIGNUP_MODE:FIRST_USER_ONLY}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_ler_a_versao_da_politica_do_ambiente_com_padrao_nao_vazio_quando_o_perfil_configura_o_consentimento(
            String perfil) throws IOException {
        // então: a versão não é literal no código nem no yml; muda por variável de ambiente
        assertThat(efetiva(perfil).get("fintrack.consent.policy-version")).matches(VERSAO);
    }
}
