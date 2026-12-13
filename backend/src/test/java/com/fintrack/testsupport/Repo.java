package com.fintrack.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Localiza a raiz do repositório a partir do diretório de trabalho do runner (backend/ ou a raiz). */
public final class Repo {

    private static final Path RAIZ = localizar();

    private Repo() {
    }

    public static Path raiz() {
        return RAIZ;
    }

    public static Path backend() {
        return RAIZ.resolve("backend");
    }

    public static Path doRepositorio(String relativo) {
        return RAIZ.resolve(relativo);
    }

    public static String ler(Path arquivo) {
        try {
            return Files.readString(arquivo, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("não consegui ler " + arquivo, e);
        }
    }

    private static Path localizar() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null) {
            if (Files.isRegularFile(p.resolve("Taskfile.yml")) && Files.isDirectory(p.resolve("docs/adr"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("raiz do repositório (Taskfile.yml + docs/adr) não encontrada acima de "
                + Path.of("").toAbsolutePath());
    }
}
