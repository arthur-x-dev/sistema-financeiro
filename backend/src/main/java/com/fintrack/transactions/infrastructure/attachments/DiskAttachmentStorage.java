package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Volume local: {@code <raiz>/<usuário>/<anexo>}. O caminho sai só de ids; a gravação vai para um temporário na mesma
 * pasta e é renomeada.
 */
public final class DiskAttachmentStorage implements AttachmentStorage {

    private final Path raiz;

    public DiskAttachmentStorage(Path raiz) {
        this.raiz = raiz;
    }

    @Override
    public void save(UUID userId, UUID id, InputStream content) {
        try {
            Path pasta = Files.createDirectories(pasta(userId));
            Path temporario = Files.createTempFile(pasta, ".envio-", ".tmp");
            try {
                Files.copy(content, temporario, StandardCopyOption.REPLACE_EXISTING);
                Files.move(temporario, pasta.resolve(id.toString()), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporario);
            }
        } catch (IOException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    @Override
    public Optional<byte[]> read(UUID userId, UUID id) {
        try {
            return Optional.of(Files.readAllBytes(arquivo(userId, id)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    @Override
    public void delete(UUID userId, UUID id) {
        try {
            Files.deleteIfExists(arquivo(userId, id));
        } catch (IOException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    @Override
    public void deleteAll(UUID userId) {
        Path pasta = pasta(userId);
        try {
            // um link no lugar da pasta sai como link: o que está do outro lado não é desta pessoa
            if (!Files.isSymbolicLink(pasta)) {
                apagarArquivos(pasta);
            }
            Files.deleteIfExists(pasta);
        } catch (NoSuchFileException e) {
            // quem nunca anexou não tem pasta, e repetir o expurgo não falha
        } catch (IOException | DirectoryIteratorException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    @Override
    public List<UUID> owners() {
        List<UUID> donos = new ArrayList<>();
        try (DirectoryStream<Path> entradas = Files.newDirectoryStream(raiz)) {
            for (Path entrada : entradas) {
                if (Files.isDirectory(entrada, LinkOption.NOFOLLOW_LINKS)) {
                    dono(entrada.getFileName().toString()).ifPresent(donos::add);
                }
            }
        } catch (NoSuchFileException e) {
            return List.of();
        } catch (IOException | DirectoryIteratorException e) {
            throw new ServicoIndisponivelException(e);
        }
        return donos;
    }

    /** Tenta todos; a primeira falha sobe depois, e a pasta fica. */
    private static void apagarArquivos(Path pasta) throws IOException {
        IOException falha = null;
        try (DirectoryStream<Path> arquivos = Files.newDirectoryStream(pasta)) {
            for (Path arquivo : arquivos) {
                try {
                    Files.deleteIfExists(arquivo);
                } catch (IOException e) {
                    falha = e;
                }
            }
        }
        if (falha != null) {
            throw falha;
        }
    }

    /** Só o nome na forma que a aplicação grava: {@code UUID.fromString} aceita também outras. */
    private static Optional<UUID> dono(String nome) {
        try {
            UUID id = UUID.fromString(nome);
            return id.toString().equals(nome) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Path pasta(UUID userId) {
        return raiz.resolve(userId.toString());
    }

    private Path arquivo(UUID userId, UUID id) {
        return pasta(userId).resolve(id.toString());
    }
}
