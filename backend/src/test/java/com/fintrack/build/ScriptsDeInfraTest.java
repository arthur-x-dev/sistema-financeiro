package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Roda no {@code task test} os testes de script que não precisam de Docker: sem isto eles viram letra morta. Cada
 * script declara no cabeçalho o que prova e que mutante mata. Os alvos de compose (M-0002) rodam em
 * {@code ScriptsDeComposeTest}.
 */
class ScriptsDeInfraTest {

    @ParameterizedTest
    @ValueSource(strings = {"tests/taskfile/alvos.sh", "tests/db/db-check.sh", "tests/docs/security-secoes.sh"})
    void deve_passar_quando_o_script_de_infraestrutura_roda_na_raiz_do_repositorio(String script) throws Exception {
        // quando
        Process p = new ProcessBuilder("bash", script)
                .directory(Repo.raiz().toFile()).redirectErrorStream(true).start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean terminou = p.waitFor(180, TimeUnit.SECONDS);

        // então
        assertThat(terminou).as("%s terminou em 180 s", script).isTrue();
        assertThat(p.exitValue()).as("%s:%n%s", script, saida).isZero();
    }

}
