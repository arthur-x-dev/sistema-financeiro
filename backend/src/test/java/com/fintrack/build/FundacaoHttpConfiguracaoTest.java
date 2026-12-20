package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

/**
 * O que a configuração de cada perfil promete para a fundação HTTP (M-0004), lido de {@code application.yml} +
 * {@code application-<perfil>.yml}: CORS fechado em TODOS os perfis, {@code dev} inclusive (ADR-0003 regra 6), e o
 * bundle de mensagens sem cair no locale do sistema (a suíte roda com {@code user.language=tr}).
 */
class FundacaoHttpConfiguracaoTest {

    private static final Pattern COM_PADRAO = Pattern.compile("\\$\\{[A-Za-z0-9_.]+:(.*)}");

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
        } else if (no instanceof List<?> l) {
            saida.put(prefixo, String.join(",", l.stream().map(String::valueOf).toList()));
        } else if (no != null) {
            saida.put(prefixo, String.valueOf(no));
        }
    }

    /** O valor depois de resolver {@code ${VAR:padrão}} para o padrão; vazio quando não há chave. */
    private static String padrao(String valor) {
        if (valor == null) {
            return "";
        }
        Matcher m = COM_PADRAO.matcher(valor.strip());
        return m.matches() ? m.group(1).strip() : valor.strip();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_deixar_a_lista_de_origens_do_cors_vazia_quando_o_perfil_e_qualquer_um(String perfil) throws IOException {
        // então: «lista vazia por padrão» em todos os perfis; a sobrescrita é só por variável de ambiente
        assertThat(padrao(efetiva(perfil).get("fintrack.cors.allowed-origins")))
                .as("fintrack.cors.allowed-origins no perfil %s", perfil).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"application.yml", "application-dev.yml", "application-test.yml", "application-prod.yml"})
    void deve_nao_citar_origem_de_dev_nem_curinga_quando_le_os_arquivos_de_configuracao(String arquivo) throws IOException {
        // dado: ADR-0003 «Passa a ser proibido: origem na lista de CORS para resolver problema de dev»
        String texto = Files.readString(Repo.backend().resolve("src/main/resources").resolve(arquivo));

        // então
        assertThat(texto).doesNotContain("localhost:5173", "127.0.0.1:5173", "allowed-origins: \"*\"", "allowed-origins: '*'",
                "allowed-origin-patterns");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_nao_cair_no_locale_do_sistema_quando_o_bundle_de_mensagens_nao_tem_o_idioma(String perfil) throws IOException {
        // então: sem isto, com user.language=tr o Spring procuraria messages_tr e perderia o texto pt-BR
        assertThat(efetiva(perfil)).containsEntry("spring.messages.fallback-to-system-locale", "false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void deve_usar_o_bundle_messages_em_utf8_quando_o_perfil_e_qualquer_um(String perfil) throws IOException {
        Map<String, String> c = efetiva(perfil);

        assertThat(c.getOrDefault("spring.messages.basename", "messages")).isEqualTo("messages");
        assertThat(c.getOrDefault("spring.messages.encoding", "UTF-8")).isEqualToIgnoringCase("UTF-8");
    }
}
