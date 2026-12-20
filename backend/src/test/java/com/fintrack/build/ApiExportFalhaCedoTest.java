package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Dívida do {@code task api:export} (M-0004): o {@code curl | awk > api.yml} sem {@code pipefail} termina com
 * código 0, imprime «atualizado» e deixa o snapshot VAZIO quando o {@code curl} falha. Este teste roda o alvo de
 * verdade numa cópia do {@code Taskfile.yml} em diretório temporário (o {@code api.yml} do repositório nunca é
 * tocado), com {@code MVN=true} no lugar do Maven e um {@code curl} falso no {@code PATH}.
 */
class ApiExportFalhaCedoTest {

    private static final String SENTINELA = "openapi: 3.1.0\n# snapshot anterior, que não pode ser perdido\n";

    private record Resultado(int codigo, String saida, String apiYml) {
    }

    private static Resultado exportar(Path tmp, String corpoDoCurlFalso) throws IOException, InterruptedException {
        Files.copy(Repo.raiz().resolve("Taskfile.yml"), tmp.resolve("Taskfile.yml"));
        Path artefatos = Files.createDirectories(tmp.resolve("docs/artifacts"));
        Files.writeString(artefatos.resolve("api.yml"), SENTINELA);
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Path curl = bin.resolve("curl");
        Files.writeString(curl, "#!/bin/sh\n" + corpoDoCurlFalso + "\n");
        Files.setPosixFilePermissions(curl, PosixFilePermissions.fromString("rwxr-xr-x"));

        ProcessBuilder pb = new ProcessBuilder("task", "api:export", "MVN=true")
                .directory(tmp.toFile()).redirectErrorStream(true);
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("NO_COLOR", "1");
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("task api:export terminou em 60 s").isTrue();
        return new Resultado(p.exitValue(), saida, Files.readString(artefatos.resolve("api.yml")));
    }

    @Test
    void deve_falhar_e_preservar_o_snapshot_quando_o_curl_nao_consegue_ler_a_aplicacao(@TempDir Path tmp) throws Exception {
        // dado: a aplicação não subiu, o curl sai com 22 (HTTP) ou 7 (conexão)
        Resultado r = exportar(tmp, "exit 22");

        // então: o alvo não mente (código ≠ 0, sem «atualizado») e o api.yml anterior continua inteiro
        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.saida().lines().map(String::strip)).as("o Task também ecoa o texto do script; só conta a linha impressa")
                .doesNotContain("docs/artifacts/api.yml atualizado");
        assertThat(r.apiYml()).isEqualTo(SENTINELA);
    }

    @Test
    void deve_gravar_o_snapshot_sem_o_bloco_servers_quando_o_curl_funciona(@TempDir Path tmp) throws Exception {
        // dado: o springdoc devolve um YAML com `servers:` (porta 18080 do export), que não pode entrar no snapshot
        String yaml = "openapi: 3.1.0\\ninfo:\\n  title: FinTrack API\\nservers:\\n- url: http://localhost:18080\\n"
                + "  description: Generated server url\\npaths: {}\\n";
        Resultado r = exportar(tmp, "printf '" + yaml + "'");

        // então: guarda contra «sempre falhar»; o comportamento do awk continua o de antes
        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.saida().lines().map(String::strip)).contains("docs/artifacts/api.yml atualizado");
        assertThat(r.apiYml()).startsWith("openapi: 3.1.0\n").contains("title: FinTrack API", "paths: {}")
                .doesNotContain("servers:", "18080");
    }

    @Test
    void deve_parar_o_maven_no_fim_mesmo_quando_o_curl_falha(@TempDir Path tmp) throws Exception {
        // dado
        Resultado r = exportar(tmp, "exit 7");

        // então: o `defer` do spring-boot:stop roda também no caminho de erro (a porta 18080 não fica presa)
        assertThat(r.saida()).contains("spring-boot:stop");
    }
}
