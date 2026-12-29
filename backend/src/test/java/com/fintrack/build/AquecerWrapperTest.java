package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M-0038: {@code .mvn/aquecer.sh} baixa o Maven do wrapper com nova tentativa (o {@code mvnw} não tem retry). Roda o script
 * de verdade numa cópia, com um {@code mvnw} falso que falha as N primeiras chamadas e um {@code sleep} falso que só anota
 * a pausa pedida.
 */
class AquecerWrapperTest {

    private record Resultado(int codigo, List<String> chamadas, List<String> pausas, String saida) {
    }

    private static Resultado aquecer(Path tmp, int falhas) throws IOException, InterruptedException {
        Path script = Files.createDirectories(tmp.resolve(".mvn")).resolve("aquecer.sh");
        Path original = Repo.doRepositorio(".mvn/aquecer.sh");
        assertThat(original).as(".mvn/aquecer.sh").isRegularFile();
        Files.copy(original, script);
        executavel(tmp.resolve("mvnw"), "#!/bin/sh\necho \"$*\" >> chamadas\n[ \"$(wc -l < chamadas)\" -gt "
                + falhas + " ]\n");
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        executavel(bin.resolve("sleep"), "#!/bin/sh\necho \"$*\" >> \"" + tmp.resolve("pausas") + "\"\n");

        ProcessBuilder pb = new ProcessBuilder("sh", ".mvn/aquecer.sh")
                .directory(tmp.toFile()).redirectErrorStream(true);
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("o script terminou em 60 s").isTrue();
        return new Resultado(p.exitValue(), linhas(tmp.resolve("chamadas")), linhas(tmp.resolve("pausas")), saida);
    }

    private static void executavel(Path arquivo, String conteudo) throws IOException {
        Files.writeString(arquivo, conteudo);
        Files.setPosixFilePermissions(arquivo, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private static List<String> linhas(Path arquivo) throws IOException {
        return Files.exists(arquivo) ? Files.readAllLines(arquivo) : List.of();
    }

    @Test
    void deve_chamar_o_wrapper_uma_vez_sem_rodar_build_quando_o_download_funciona(@TempDir Path tmp) throws Exception {
        // prova: uma chamada só de versão, sem pausa
        // mata: repetir mesmo dando certo; aquecer com um goal (package, test) que o retry repetiria inteiro
        Resultado r = aquecer(tmp, 0);

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.chamadas()).hasSize(1);
        assertThat(List.of(r.chamadas().get(0).split(" ")))
                .containsAnyOf("-v", "--version")
                .allSatisfy(arg -> assertThat(arg).startsWith("-"));
        assertThat(r.pausas()).isEmpty();
    }

    @Test
    void deve_tentar_de_novo_apos_dez_segundos_quando_o_download_falha(@TempDir Path tmp) throws Exception {
        // prova: falha duas vezes e passa na terceira, com 10 s entre tentativas
        // mata: sem laço; sem pausa entre as tentativas
        Resultado r = aquecer(tmp, 2);

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.chamadas()).hasSize(3);
        assertThat(r.pausas()).containsExactly("10", "10");
    }

    @Test
    void deve_falhar_na_quinta_tentativa_quando_o_download_nunca_funciona(@TempDir Path tmp) throws Exception {
        // prova: cinco chamadas, quatro pausas, código de erro
        // mata: laço sem fim; engolir a falha (`|| true`) e sair 0; pausar depois da última tentativa
        Resultado r = aquecer(tmp, 99);

        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.chamadas()).hasSize(5);
        assertThat(r.pausas()).containsExactly("10", "10", "10", "10");
    }

    @Test
    void deve_expor_o_alvo_wrapper_aquecer_quando_o_ci_so_fala_com_o_taskfile(@TempDir Path tmp) throws Exception {
        // prova: `task --dry wrapper:aquecer` roda o script
        // mata: faltar o alvo, ou o alvo repetir o laço por conta própria
        ProcessBuilder pb = new ProcessBuilder("task", "--dry", "wrapper:aquecer")
                .directory(Repo.raiz().toFile()).redirectErrorStream(true);
        pb.environment().put("NO_COLOR", "1");
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();

        assertThat(p.exitValue()).as(saida).isZero();
        assertThat(saida).contains("sh .mvn/aquecer.sh");
    }
}
