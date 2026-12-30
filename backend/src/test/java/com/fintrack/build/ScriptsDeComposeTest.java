package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Roda no {@code task test} o teste de script dos alvos de infraestrutura local (M-0002), que não precisa de Docker:
 * sem isto ele vira letra morta. O script declara no cabeçalho o que prova e que mutante mata. Os scripts de
 * build e qualidade (M-0001) rodam em {@code ScriptsDeInfraTest}.
 */
class ScriptsDeComposeTest {

    private static final String SCRIPT = "tests/taskfile/alvos-infra.sh";

    @Test
    void deve_passar_quando_o_script_dos_alvos_de_compose_roda_na_raiz_do_repositorio() throws Exception {
        rodar(SCRIPT);
    }

    @Test
    void deve_passar_quando_o_script_do_simulador_roda_na_raiz_do_repositorio() throws Exception {
        // prova: M-0063, `task up:simulado` e os segredos da fase · os mutantes estão no cabeçalho do script
        rodar("tests/taskfile/simulado.sh");
    }

    private static void rodar(String script) throws Exception {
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
