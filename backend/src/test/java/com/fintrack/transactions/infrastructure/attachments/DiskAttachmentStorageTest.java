package com.fintrack.transactions.infrastructure.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** M-0057: o volume local (D6). Caminho {@code <raiz>/<usuário>/<anexo>}, só de ids. */
class DiskAttachmentStorageTest {

    private final UUID ana = UUID.randomUUID();
    private final UUID bia = UUID.randomUUID();
    private final UUID anexo = UUID.randomUUID();

    @TempDir
    Path raiz;

    private DiskAttachmentStorage disco() {
        return new DiskAttachmentStorage(raiz);
    }

    private List<Path> arquivos() throws IOException {
        try (Stream<Path> tudo = Files.walk(raiz)) {
            return tudo.filter(Files::isRegularFile).toList();
        }
    }

    private static InputStream bytes() {
        return new ByteArrayInputStream(pdf());
    }

    // prova: o caminho sai dos ids e o conteúdo volta igual · mata: nome enviado no caminho; extensão; um diretório só
    @Test
    void deve_gravar_no_caminho_dos_ids_e_devolver_os_mesmos_bytes() throws IOException {
        disco().save(ana, anexo, bytes());

        assertThat(arquivos()).containsExactly(raiz.resolve(ana.toString()).resolve(anexo.toString()));
        assertThat(disco().read(ana, anexo)).hasValueSatisfying(b -> assertThat(b).isEqualTo(pdf()));
        assertThat(disco().read(bia, anexo)).isEmpty();
    }

    // prova: a gravação que morre no meio não deixa nada · mata: escrever direto no arquivo final sem apagar; temporário
    // esquecido; IOException virando 500 sem nome (UncheckedIOException)
    @Test
    void deve_nao_deixar_arquivo_quando_a_gravacao_falha_no_meio() throws IOException {
        InputStream quebra = new InputStream() {
            private int lidos;

            @Override
            public int read() throws IOException {
                if (lidos++ < 20_000) {
                    return 'x';
                }
                throw new IOException("test-disco-cheio");
            }
        };

        assertThatThrownBy(() -> disco().save(ana, anexo, quebra)).isInstanceOf(ServicoIndisponivelException.class);

        assertThat(arquivos()).isEmpty();
        assertThat(disco().read(ana, anexo)).isEmpty();
    }

    // prova: volume que não deixa criar o diretório é indisponibilidade · mata: erro engolido (linha sem arquivo)
    @Test
    void deve_acusar_indisponibilidade_quando_o_diretorio_nao_se_cria() throws IOException {
        Files.writeString(raiz.resolve(ana.toString()), "test-arquivo-no-lugar-do-diretorio");

        assertThatThrownBy(() -> disco().save(ana, anexo, bytes())).isInstanceOf(ServicoIndisponivelException.class);
    }

    // prova: apagar pode repetir · mata: NoSuchFileException no segundo delete; apagar o diretório dos outros
    @Test
    void deve_apagar_um_e_apagar_todos_os_da_pessoa_podendo_repetir() throws IOException {
        DiskAttachmentStorage disco = disco();
        UUID outro = UUID.randomUUID();
        disco.save(ana, anexo, bytes());
        disco.save(ana, outro, bytes());
        disco.save(bia, anexo, bytes());

        disco.delete(ana, anexo);
        disco.delete(ana, anexo);
        assertThat(disco.read(ana, anexo)).isEmpty();
        assertThat(disco.read(ana, outro)).isPresent();

        disco.deleteAll(ana);
        disco.deleteAll(ana);
        disco.deleteAll(UUID.randomUUID());

        assertThat(raiz.resolve(ana.toString())).doesNotExist();
        assertThat(arquivos()).containsExactly(raiz.resolve(bia.toString()).resolve(anexo.toString()));
    }
}
