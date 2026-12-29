package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M-0040: um repositório que aceita a conexão e não responde. Sem {@code aether.connector.requestTimeout} o Maven 3.9.11
 * espera 30 minutos (o padrão). Mede o efeito do {@code .mvn/maven.config} no Maven do wrapper, como o
 * {@code MavenNovaTentativaIT}; repositório local vazio e temporário, nada sai para a rede.
 */
class MavenTransferenciaTravadaIT {

    private static final byte[] POM_PAI = ("<project><modelVersion>4.0.0</modelVersion><groupId>com.exemplo</groupId>"
            + "<artifactId>pai</artifactId><version>1</version><packaging>pom</packaging></project>")
            .getBytes(StandardCharsets.UTF_8);

    private record Resultado(boolean terminou, int codigo, String saida) {
    }

    /** Responde o POM pai depois de {@code atraso} ms; com atraso negativo, nunca responde. */
    private static Resultado resolver(Path tmp, long atraso, int esperaSegundos) throws Exception {
        List<Socket> abertas = new CopyOnWriteArrayList<>();
        try (ServerSocket servidor = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (!servidor.isClosed()) {
                    try {
                        Socket conexao = servidor.accept();
                        abertas.add(conexao);
                        Thread.ofVirtual().start(() -> atender(conexao, atraso));
                    } catch (IOException fechado) {
                        return;
                    }
                }
            });
            montar(tmp, servidor.getLocalPort());
            ProcessBuilder pb = new ProcessBuilder("./mvnw", "-B", "-s", "settings.xml", "-gs", "settings.xml",
                    "-Dmaven.repo.local=" + tmp.resolve("repositorio"), "validate")
                    .directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(tmp.resolve("saida.log").toFile());
            List.of("MAVEN_ARGS", "MAVEN_CONFIG", "MAVEN_BASEDIR", "MAVEN_PROJECTBASEDIR")
                    .forEach(pb.environment()::remove);
            pb.environment().put("JAVA_HOME", System.getProperty("java.home"));
            Process p = pb.start();
            boolean terminou = p.waitFor(esperaSegundos, TimeUnit.SECONDS);
            if (!terminou) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly().waitFor();
            }
            return new Resultado(terminou, p.exitValue(), Files.readString(tmp.resolve("saida.log")));
        } finally {
            for (Socket s : abertas) {
                s.close();
            }
        }
    }

    private static void atender(Socket conexao, long atraso) {
        try {
            InputStream entrada = conexao.getInputStream();
            byte[] pedido = new byte[8192];
            int lidos = entrada.read(pedido);
            if (lidos < 0 || atraso < 0) {
                return;
            }
            String linha = new String(pedido, 0, lidos, StandardCharsets.US_ASCII).lines().findFirst().orElse("");
            if (linha.contains(".pom.sha1")) {
                responder(conexao, sha1(POM_PAI).getBytes(StandardCharsets.US_ASCII));
            } else if (linha.contains(".pom ")) {
                // agenda a resposta em vez de dormir (R10); a conexão fica aberta e calada até lá
                CompletableFuture.delayedExecutor(atraso, TimeUnit.MILLISECONDS)
                        .execute(() -> responder(conexao, POM_PAI));
            } else {
                responder(conexao, null);
            }
        } catch (IOException ignorada) {
            // o Maven desistiu ou o teste fechou a conexão
        }
    }

    /** Sem corpo, responde 404. */
    private static void responder(Socket conexao, byte[] corpo) {
        try {
            String cabecalho = "HTTP/1.1 " + (corpo == null ? "404 X" : "200 OK") + "\r\nContent-Length: "
                    + (corpo == null ? 0 : corpo.length) + "\r\nConnection: close\r\n\r\n";
            conexao.getOutputStream().write(cabecalho.getBytes(StandardCharsets.US_ASCII));
            if (corpo != null) {
                conexao.getOutputStream().write(corpo);
            }
            conexao.close();
        } catch (IOException ignorada) {
            // o Maven desistiu ou o teste fechou a conexão
        }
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
        Files.copy(Repo.doRepositorio(".mvn/maven.config"), tmp.resolve(".mvn/maven.config"));
        Files.writeString(tmp.resolve("pom.xml"), "<project><modelVersion>4.0.0</modelVersion><parent>"
                + "<groupId>com.exemplo</groupId><artifactId>pai</artifactId><version>1</version><relativePath/></parent>"
                + "<artifactId>filho</artifactId><packaging>pom</packaging></project>");
        Files.writeString(tmp.resolve("settings.xml"), "<settings><mirrors><mirror><id>falso</id><mirrorOf>*</mirrorOf>"
                + "<url>http://127.0.0.1:" + porta + "/</url></mirror></mirrors></settings>");
    }

    @Test
    void deve_desistir_em_menos_de_um_minuto_quando_o_repositorio_nao_responde(@TempDir Path tmp) throws Exception {
        // prova: o build falha com «Read timed out» em vez de ficar parado
        // mata: sem requestTimeout; nome de propriedade errado (ignorado em silêncio); valor de vários minutos
        Resultado r = resolver(tmp, -1, 60);

        assertThat(r.terminou()).as("o Maven desistiu em 60 s:%n%s", r.saida()).isTrue();
        assertThat(r.codigo()).as(r.saida()).isNotZero();
        assertThat(r.saida()).contains("Read timed out");
    }

    @Test
    void deve_esperar_quando_o_repositorio_demora_12_segundos(@TempDir Path tmp) throws Exception {
        // prova: resposta lenta, mas que chega, não derruba o build
        // mata: requestTimeout curto demais (10 s ou menos)
        Resultado r = resolver(tmp, 12_000, 90);

        assertThat(r.terminou()).as(r.saida()).isTrue();
        assertThat(r.codigo()).as(r.saida()).isZero();
    }
}
