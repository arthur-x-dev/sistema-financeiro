package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M-0038: o efeito do {@code .mvn/maven.config}, medido no Maven que o wrapper baixa. Propriedade do resolver com nome
 * errado é ignorada em silêncio, então ler o arquivo não prova nada. Um projeto descartável, com o {@code mvnw} e o
 * {@code .mvn/} do repositório, pede o POM pai a um servidor local que falha as primeiras respostas; o repositório local é
 * vazio e temporário, e nada sai para a rede ({@code validate} de projeto {@code pom} não baixa plugin). O intervalo entre
 * tentativas vai na linha de comando só para o teste não esperar os 5 s padrão.
 */
class MavenNovaTentativaIT {

    /** Falha sem resposta: o servidor fecha a conexão. */
    private static final int FECHA = 0;

    private static final byte[] POM_PAI = ("<project><modelVersion>4.0.0</modelVersion><groupId>com.exemplo</groupId>"
            + "<artifactId>pai</artifactId><version>1</version><packaging>pom</packaging></project>")
            .getBytes(StandardCharsets.UTF_8);

    private record Resultado(int codigo, int pedidosDoPom, String saida) {
    }

    /** O n-ésimo pedido do POM recebe {@code falhas.get(n)}; acabada a lista, recebe o POM. */
    private static Resultado resolver(Path tmp, List<Integer> falhas) throws Exception {
        AtomicInteger pedidos = new AtomicInteger();
        HttpServer servidor = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        servidor.createContext("/", troca -> {
            try (troca) {
                String caminho = troca.getRequestURI().getPath();
                if (caminho.endsWith(".pom")) {
                    int n = pedidos.getAndIncrement();
                    if (n < falhas.size()) {
                        if (falhas.get(n) != FECHA) {
                            troca.sendResponseHeaders(falhas.get(n), -1);
                        }
                        return;
                    }
                    responder(troca.getResponseBody(), troca, POM_PAI);
                } else if (caminho.endsWith(".pom.sha1")) {
                    responder(troca.getResponseBody(), troca, sha1(POM_PAI).getBytes(StandardCharsets.UTF_8));
                } else {
                    troca.sendResponseHeaders(404, -1);
                }
            }
        });
        servidor.start();
        try {
            montar(tmp, servidor.getAddress().getPort());
            ProcessBuilder pb = new ProcessBuilder("./mvnw", "-B", "-s", "settings.xml", "-gs", "settings.xml",
                    "-Dmaven.repo.local=" + tmp.resolve("repositorio"),
                    "-Daether.connector.http.retryHandler.interval=10", "validate")
                    .directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(tmp.resolve("saida.log").toFile());
            List.of("MAVEN_ARGS", "MAVEN_CONFIG", "MAVEN_BASEDIR", "MAVEN_PROJECTBASEDIR")
                    .forEach(pb.environment()::remove);
            pb.environment().put("JAVA_HOME", System.getProperty("java.home"));
            Process p = pb.start();
            boolean terminou = p.waitFor(120, TimeUnit.SECONDS);
            if (!terminou) {
                p.destroyForcibly();
            }
            assertThat(terminou).as("o Maven terminou em 120 s").isTrue();
            return new Resultado(p.exitValue(), pedidos.get(), Files.readString(tmp.resolve("saida.log")));
        } finally {
            servidor.stop(0);
        }
    }

    private static void responder(OutputStream corpo, com.sun.net.httpserver.HttpExchange troca, byte[] bytes)
            throws IOException {
        troca.sendResponseHeaders(200, bytes.length);
        corpo.write(bytes);
    }

    private static String sha1(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void montar(Path tmp, int porta) throws IOException {
        Files.copy(Repo.doRepositorio("mvnw"), tmp.resolve("mvnw"), StandardCopyOption.COPY_ATTRIBUTES);
        Path wrapper = Files.createDirectories(tmp.resolve(".mvn/wrapper"));
        Files.copy(Repo.doRepositorio(".mvn/wrapper/maven-wrapper.properties"), wrapper.resolve("maven-wrapper.properties"));
        Path config = Repo.doRepositorio(".mvn/maven.config");
        if (Files.exists(config)) {
            Files.copy(config, tmp.resolve(".mvn/maven.config"));
        }
        Files.writeString(tmp.resolve("pom.xml"), "<project><modelVersion>4.0.0</modelVersion><parent>"
                + "<groupId>com.exemplo</groupId><artifactId>pai</artifactId><version>1</version><relativePath/></parent>"
                + "<artifactId>filho</artifactId><packaging>pom</packaging></project>");
        Files.writeString(tmp.resolve("settings.xml"), "<settings><mirrors><mirror><id>falso</id><mirrorOf>*</mirrorOf>"
                + "<url>http://127.0.0.1:" + porta + "/</url></mirror></mirrors></settings>");
    }

    @Test
    void deve_insistir_ate_a_sexta_tentativa_quando_o_repositorio_responde_429_e_5xx(@TempDir Path tmp) throws Exception {
        // prova: 500, 502, 503, 504 e 429 seguidos, um POM na sexta resposta, build verde
        // mata: tirar 429, 500, 502, 503 ou 504 da lista; count menor que 5; nome de propriedade errado (ignorado)
        Resultado r = resolver(tmp, List.of(500, 502, 503, 504, 429));

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.pedidosDoPom()).isEqualTo(6);
    }

    @Test
    void deve_insistir_ate_a_sexta_tentativa_quando_a_conexao_fecha_sem_resposta(@TempDir Path tmp) throws Exception {
        // prova: quatro conexões fechadas sem resposta; o padrão do resolver (3 novas tentativas) não basta
        // mata: não declarar o count, ou declará-lo com o nome do wagon ou do resolver 2
        Resultado r = resolver(tmp, List.of(FECHA, FECHA, FECHA, FECHA));

        assertThat(r.codigo()).as(r.saida()).isZero();
        assertThat(r.pedidosDoPom()).isEqualTo(5);
    }

    @Test
    void deve_desistir_depois_de_seis_pedidos_quando_o_503_nao_passa(@TempDir Path tmp) throws Exception {
        // prova: repositório fora do ar falha o build, com número de pedidos limitado
        // mata: count exagerado (o CI fica preso esperando um repositório caído)
        Resultado r = resolver(tmp, java.util.Collections.nCopies(50, 503));

        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.pedidosDoPom()).isEqualTo(6);
    }

    @Test
    void deve_pedir_uma_vez_so_quando_o_artefato_nao_existe(@TempDir Path tmp) throws Exception {
        // prova: 404 é resposta definitiva
        // mata: pôr 404 na lista de códigos repetidos
        Resultado r = resolver(tmp, List.of(404, 404, 404, 404, 404, 404, 404));

        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.pedidosDoPom()).isEqualTo(1);
    }
}
