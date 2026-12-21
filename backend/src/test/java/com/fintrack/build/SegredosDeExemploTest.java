package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0025: o {@code task secrets} (gitleaks) varre a história inteira e só libera valor com o prefixo combinado na
 * {@code .gitleaks.toml}. Estes testes não precisam de Docker e seguram o que o hook de segredos local não segura:
 * (1) todo valor de {@code password} nos exemplos do {@code api.yml} e do código de produção tem prefixo liberado;
 * (2) o {@code .gitleaksignore} guarda só as duas impressões digitais do commit {@code eb2e7e0} (exemplo de
 * documentação) e não vira porta aberta; (3) a {@code .gitleaks.toml} não foi afrouxada para fazer o achado sumir.
 */
class SegredosDeExemploTest {

    private static final String COMMIT = "eb2e7e0a1d5daea075fceab133776d8dfc3675f2";
    private static final List<String> IMPRESSOES_DIGITAIS = List.of(
            COMMIT + ":backend/src/main/java/com/fintrack/auth/api/CadastroController.java:generic-api-key:65",
            COMMIT + ":docs/artifacts/api.yml:generic-api-key:23");
    private static final String ALLOWLIST_COMBINADA = "(?i)^(test|fake|dummy|exemplo|segredo)";
    private static final Pattern PASSWORD_EM_JSON = Pattern.compile("\"password\"\\s*:\\s*\"([^\"]*)\"");

    /** O prefixo liberado, lido da {@code .gitleaks.toml} (a fonte da verdade), não copiado aqui. */
    private static Pattern prefixoLiberado() {
        String toml = Repo.ler(Repo.doRepositorio(".gitleaks.toml"));
        Matcher m = Pattern.compile("regexes\\s*=\\s*\\['''(.+?)'''\\]").matcher(toml);
        assertThat(m.find()).as("a allowlist com regexes na .gitleaks.toml").isTrue();
        return Pattern.compile(m.group(1));
    }

    private static boolean liberado(String valor) {
        return prefixoLiberado().matcher(valor).find();
    }

    @SuppressWarnings("unchecked")
    private static void coletar(Object no, List<String> valores) {
        if (no instanceof Map<?, ?> mapa) {
            ((Map<Object, Object>) mapa).forEach((chave, valor) -> {
                if ("password".equals(String.valueOf(chave)) && valor instanceof String texto) {
                    valores.add(texto);
                }
                coletar(valor, valores);
            });
        } else if (no instanceof Iterable<?> itens) {
            itens.forEach(item -> coletar(item, valores));
        }
    }

    @Test
    void deve_ter_prefixo_liberado_em_todo_password_de_exemplo_quando_o_api_yml_e_lido() {
        Object api = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        List<String> valores = new ArrayList<>();
        coletar(api, valores);
        assertThat(valores).as("o api.yml tem ao menos um exemplo com password (o do cadastro)").isNotEmpty();
        assertThat(valores).as("valores de password de exemplo sem prefixo liberado no api.yml")
                .allSatisfy(v -> assertThat(liberado(v)).as(v).isTrue());
    }

    @Test
    void deve_ter_prefixo_liberado_em_todo_password_de_exemplo_quando_o_codigo_de_producao_e_lido() throws IOException {
        List<String> valores = new ArrayList<>();
        try (Stream<Path> arquivos = Files.walk(Repo.backend().resolve("src/main"))) {
            for (Path arquivo : arquivos.filter(Files::isRegularFile).toList()) {
                Matcher m = PASSWORD_EM_JSON.matcher(Files.readString(arquivo));
                while (m.find()) {
                    valores.add(m.group(1));
                }
            }
        }
        assertThat(valores).as("o CadastroController tem o exemplo de pedido com password").isNotEmpty();
        assertThat(valores).as("valores de password de exemplo sem prefixo liberado em src/main")
                .allSatisfy(v -> assertThat(liberado(v)).as(v).isTrue());
    }

    @Test
    void deve_recusar_o_valor_antigo_e_aceitar_os_prefixos_combinados_quando_o_criterio_e_aplicado() {
        assertThat(liberado("uma-senha-longa-123")).isFalse();
        assertThat(liberado("exemplo-senha-longa-123")).isTrue();
        assertThat(liberado("test-abc")).isTrue();
        assertThat(liberado("Segredo-abc")).isTrue();
        assertThat(liberado("senha-exemplo")).isFalse();
    }

    @Test
    void deve_guardar_so_as_duas_impressoes_digitais_do_eb2e7e0_quando_o_gitleaksignore_e_lido() throws IOException {
        Path arquivo = Repo.doRepositorio(".gitleaksignore");
        assertThat(arquivo).as(".gitleaksignore na raiz (o gitleaks o lê dali)").exists();
        List<String> linhas = Files.readAllLines(arquivo);
        List<String> entradas = linhas.stream().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        assertThat(entradas).as("nada além dos dois achados do eb2e7e0").containsExactlyInAnyOrderElementsOf(IMPRESSOES_DIGITAIS);
        assertThat(entradas).allSatisfy(e -> assertThat(e).matches("[0-9a-f]{40}:[^:\\s*?]+:[a-z0-9-]+:\\d+"));
        assertThat(linhas.stream().filter(l -> l.strip().startsWith("#")).map(String::toLowerCase))
                .as("um comentário diz que é exemplo de documentação")
                .anyMatch(l -> l.contains("exemplo") && l.contains("documenta"));
    }

    @Test
    void deve_manter_a_allowlist_combinada_e_sem_caminho_ignorado_quando_a_gitleaks_toml_e_lida() {
        String toml = Repo.ler(Repo.doRepositorio(".gitleaks.toml"));
        assertThat(prefixoLiberado().pattern()).isEqualTo(ALLOWLIST_COMBINADA);
        assertThat(toml).contains("useDefault = true");
        assertThat(toml).as("sem ignorar caminho, commit ou parada para fazer o achado sumir")
                .doesNotContain("paths =").doesNotContain("commits =").doesNotContain("stopwords");
    }
}
