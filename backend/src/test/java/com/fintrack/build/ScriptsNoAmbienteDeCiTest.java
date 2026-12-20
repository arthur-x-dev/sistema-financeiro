package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * M-0003: os scripts de Taskfile leem a saída de {@code task --dry}, e o Task 3.55 a colore quando {@code CI=true}
 * ou {@code FORCE_COLOR} estão no ambiente (só {@code NO_COLOR} a desliga). O {@code ScriptsDeInfraTest} e o
 * {@code ScriptsDeComposeTest} rodam no ambiente de quem chama e por isso passavam na máquina e quebravam no
 * GitHub Actions. Aqui o ambiente do processo é montado de forma explícita, com {@code NO_COLOR} removido.
 */
class ScriptsNoAmbienteDeCiTest {

    @ParameterizedTest
    @CsvSource({
            "tests/taskfile/alvos.sh,CI,true",
            "tests/taskfile/alvos.sh,FORCE_COLOR,1",
            "tests/taskfile/alvos-infra.sh,CI,true",
            "tests/taskfile/alvos-infra.sh,FORCE_COLOR,1"})
    void deve_passar_quando_o_ambiente_pede_saida_colorida_do_task(String script, String variavel, String valor)
            throws Exception {
        // dado
        ProcessBuilder pb = new ProcessBuilder("bash", script)
                .directory(Repo.raiz().toFile()).redirectErrorStream(true);
        pb.environment().remove("NO_COLOR");
        pb.environment().put(variavel, valor);

        // quando
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean terminou = p.waitFor(180, TimeUnit.SECONDS);

        // então
        assertThat(terminou).as("%s terminou em 180 s", script).isTrue();
        assertThat(p.exitValue()).as("%s com %s=%s:%n%s", script, variavel, valor, saida).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tests/taskfile/alvos.sh", "tests/taskfile/alvos-infra.sh"})
    void deve_forcar_no_color_quando_o_script_chama_task_dry(String script) throws Exception {
        // dado
        List<String> linhas = Files.readAllLines(Repo.doRepositorio(script));

        // quando
        List<String> semNoColor = linhas.stream()
                .filter(l -> !l.stripLeading().startsWith("#"))
                .filter(l -> l.contains("task --dry"))
                .filter(l -> !l.contains("NO_COLOR=1"))
                .toList();

        // então
        assertThat(linhas.stream().anyMatch(l -> l.contains("task --dry"))).as("%s usa task --dry", script).isTrue();
        assertThat(semNoColor).as("chamadas de `task --dry` sem NO_COLOR=1 em %s", script).isEmpty();
    }

}
