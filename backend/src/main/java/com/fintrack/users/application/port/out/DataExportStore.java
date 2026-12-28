package com.fintrack.users.application.port.out;

import com.fintrack.users.application.port.in.DataExport;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Os pedidos de exportação, na transação de quem chama. */
public interface DataExportStore {

    /** Um pedido à espera do job. */
    record PedidoPendente(UUID id, UUID usuario) {
    }

    Optional<DataExport> buscarPendente(UUID usuario);

    /** {@code false} se o usuário já tem um pendente; nesse caso nada é gravado. */
    boolean inserirPendente(UUID usuario, DataExport pedido);

    Optional<DataExport> buscar(UUID usuario, UUID id);

    List<PedidoPendente> pendentes();

    void concluir(UUID id, String dados, Instant quando, Instant expira);

    void falhar(UUID id, Instant quando, Instant expira);

    /** Apaga os {@code READY} e {@code FAILED} do usuário, menos {@code atual}. */
    void apagarAnteriores(UUID usuario, UUID atual);

    int apagarVencidos(Instant agora);
}
