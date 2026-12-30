package com.fintrack.shared.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A tabela do outbox, vista pelo relay. */
public interface OutboxStore {

    /**
     * Trava e devolve as próximas pendentes depois de {@code after} (nulo: do começo), por instante e id, pulando as
     * que outra transação segura.
     */
    List<OutboxMessage> lockPending(OutboxMessage after, int limit);

    /** Marca a linha como publicada; se falhar, a transação em curso segue utilizável. */
    void markPublished(UUID id, Instant at);

    /** Apaga o que foi publicado antes de {@code cutoff} e devolve quantas linhas saíram. */
    int deletePublishedBefore(Instant cutoff);
}
