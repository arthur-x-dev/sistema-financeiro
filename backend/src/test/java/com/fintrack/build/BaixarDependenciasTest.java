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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M-0040: {@code .mvn/baixar.sh} baixa o que os jobs usam, repetindo o comando que falhar. O cache do {@code setup-java}
 * é gravado pelo primeiro job que termina, o {@code lint}, que não resolve nada do surefire e do failsafe; sem este passo,
 * cada job pede esses arquivos ao Maven Central toda vez. Roda o script numa cópia, com {@code mvnw} e {@code sleep}
 * falsos. Que o conjunto baixado é completo só se prova com rede (ficha, «Pronto quando»).
 */
class BaixarDependenciasTest {

    private record Resultado(int codigo, List<String> chamadas, List<String> pausas, String saida) {
    }

    /** As {@code falhas} primeiras chamadas cujos argumentos casam com o padrão de {@code case} do shell falham. */
    private static Resultado baixar(Path tmp, String padrao, int falhas) throws IOException, InterruptedException {
        Path script = Files.createDirectories(tmp.resolve(".mvn")).resolve("baixar.sh");
        Path original = Repo.doRepositorio(".mvn/baixar.sh");
        assertThat(original).as(".mvn/baixar.sh").isRegularFile();
        Files.copy(original, script);
        executavel(tmp.resolve("mvnw"), """
                #!/bin/sh
                echo "$*" >> chamadas
                case "$*" in
                  %s) echo x >> casadas; [ "$(wc -l < casadas)" -gt %d ] ;;
                esac
                """.formatted(padrao, falhas));
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        executavel(bin.resolve("sleep"), "#!/bin/sh\necho \"$*\" >> \"" + tmp.resolve("pausas") + "\"\n");

        ProcessBuilder pb = new ProcessBuilder("sh", ".mvn/baixar.sh")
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

    private static List<String> argumentos(String chamada) {
        return List.of(chamada.trim().split("\\s+"));
    }

    private static String valor(List<String> args, String propriedade) {
        return args.stream().filter(a -> a.startsWith("-D" + propriedade + "="))
                .map(a -> a.substring(a.indexOf('=') + 1)).findFirst().orElse("");
    }

    private static boolean existeClasseDeTeste(String nome) throws IOException {
        try (Stream<Path> arquivos = Files.walk(Repo.doRepositorio("backend/src/test/java"))) {
            return arquivos.anyMatch(a -> a.getFileName().toString().equals(nome + ".java"));
        }
    }

    @Test
    void deve_resolver_plugins_e_dependencias_uma_vez_quando_tudo_funciona(@TempDir Path tmp) throws Exception {
        // prova: toda chamada é do projeto de backend/, há um dependency:go-offline, nada se repete e não há pausa
        // mata: repetir mesmo dando certo; esquecer o -f; baixar só o que um estágio usa (sem go-offline)
        Resultado r = baixar(tmp, "*", 0);

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.chamadas()).isNotEmpty().doesNotHaveDuplicates()
                .allSatisfy(c -> assertThat(argumentos(c)).containsSequence("-f", "backend/pom.xml"));
        assertThat(r.chamadas()).anySatisfy(c -> assertThat(c).contains("dependency:go-offline"));
        assertThat(r.pausas()).isEmpty();
    }

    @Test
    void deve_executar_um_teste_no_surefire_e_no_failsafe_quando_baixa_os_provedores(@TempDir Path tmp) throws Exception {
        // prova: um `verify` com -Dtest e -Dit.test apontando para uma classe *Test que existe (sem contêiner). O provedor
        //        (surefire-junit-platform, junit-platform-launcher) só é resolvido quando há teste para rodar (medido)
        // mata: -DskipTests; seleção vazia ou de classe inexistente; escolher um *IT ou *E2E (exigiria Docker)
        Resultado r = baixar(tmp, "*", 0);

        List<String> verify = r.chamadas().stream().map(BaixarDependenciasTest::argumentos)
                .filter(a -> a.contains("verify")).findFirst()
                .orElseThrow(() -> new AssertionError("nenhuma chamada com verify: " + r.chamadas()));
        assertThat(verify).noneMatch(a -> a.startsWith("-DskipTests") || a.startsWith("-Dmaven.test.skip"));
        for (String propriedade : List.of("test", "it.test")) {
            String classe = valor(verify, propriedade);
            assertThat(classe).as("-D%s em %s", propriedade, verify).endsWith("Test");
            assertThat(existeClasseDeTeste(classe)).as("a classe %s existe", classe).isTrue();
        }
    }

    @Test
    void deve_rodar_a_analise_do_spotbugs_quando_baixa_o_que_o_lint_usa(@TempDir Path tmp) throws Exception {
        // prova: um comando compila e roda `spotbugs:spotbugs`; o findsecbugs-plugin só é resolvido ao analisar, o
        //        go-offline não o vê (achado na prova sem rede). Sem objetivo `:check`: achado do lint não é falha de download
        // mata: confiar só no go-offline; analisar sem compilar (nada a analisar); `spotbugs:check`, que repetiria 5 vezes
        Resultado r = baixar(tmp, "*", 0);

        assertThat(r.chamadas()).anySatisfy(c -> assertThat(argumentos(c)).containsSubsequence("compile", "spotbugs:spotbugs"));
        assertThat(r.chamadas()).allSatisfy(c -> assertThat(argumentos(c)).noneMatch(a -> a.endsWith(":check")));
    }

    @Test
    void deve_repetir_o_comando_apos_dez_segundos_quando_o_primeiro_download_falha(@TempDir Path tmp) throws Exception {
        // prova: a primeira chamada falha duas vezes, é repetida igual e o script segue até o fim
        // mata: sem laço; sem pausa
        Resultado r = baixar(tmp, "*", 2);

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.chamadas().size()).isGreaterThanOrEqualTo(3);
        assertThat(r.chamadas().subList(0, 3)).containsOnly(r.chamadas().get(0));
        assertThat(r.pausas()).containsExactly("10", "10");
    }

    @Test
    void deve_repetir_o_verify_quando_a_falha_e_no_segundo_comando(@TempDir Path tmp) throws Exception {
        // prova: o laço vale para todo comando, não só para o primeiro
        // mata: repetir só o go-offline e rodar o verify uma vez
        Resultado r = baixar(tmp, "*verify*", 2);

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.chamadas().stream().filter(c -> argumentos(c).contains("verify")).toList()).hasSize(3);
        assertThat(r.pausas()).containsExactly("10", "10");
    }

    @Test
    void deve_desistir_na_quinta_tentativa_quando_o_download_nunca_funciona(@TempDir Path tmp) throws Exception {
        // prova: cinco chamadas iguais, quatro pausas, erro; nenhum comando seguinte roda
        // mata: laço sem fim; `|| true`; seguir para o próximo comando depois de desistir
        Resultado r = baixar(tmp, "*", 99);

        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.chamadas()).hasSize(5).containsOnly(r.chamadas().get(0));
        assertThat(r.pausas()).containsExactly("10", "10", "10", "10");
    }

    @Test
    void deve_expor_o_alvo_deps_baixar_quando_o_ci_so_fala_com_o_taskfile() throws Exception {
        // prova: `task --dry deps:baixar` roda o script
        // mata: faltar o alvo, ou o alvo ter os comandos soltos, sem a nova tentativa
        ProcessBuilder pb = new ProcessBuilder("task", "--dry", "deps:baixar")
                .directory(Repo.raiz().toFile()).redirectErrorStream(true);
        pb.environment().put("NO_COLOR", "1");
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();

        assertThat(p.exitValue()).as(saida).isZero();
        assertThat(saida).contains("sh .mvn/baixar.sh");
    }
}
