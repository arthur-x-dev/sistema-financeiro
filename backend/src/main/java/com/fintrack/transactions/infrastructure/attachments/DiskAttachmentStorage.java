package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
            try (DirectoryStream<Path> arquivos = Files.newDirectoryStream(pasta)) {
                for (Path arquivo : arquivos) {
                    Files.deleteIfExists(arquivo);
                }
            }
            Files.deleteIfExists(pasta);
        } catch (NoSuchFileException e) {
            // quem nunca anexou não tem pasta, e repetir o expurgo não falha
        } catch (IOException e) {
            throw new ServicoIndisponivelException(e);
        }
    }

    private Path pasta(UUID userId) {
        return raiz.resolve(userId.toString());
    }

    private Path arquivo(UUID userId, UUID id) {
        return pasta(userId).resolve(id.toString());
    }
}
