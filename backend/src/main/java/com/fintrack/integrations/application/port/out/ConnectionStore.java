package com.fintrack.integrations.application.port.out;

import com.fintrack.integrations.application.port.in.ConnectionView;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A tabela das conexões bancárias, na transação de quem chama. */
public interface ConnectionStore {

    /**
     * @throws com.fintrack.shared.problem.ConflitoException com outra pendente da pessoa no provedor e instituição
     * @throws com.fintrack.shared.problem.CampoInvalidoException com uma instituição que não existe
     */
    void insert(UUID userId, ConnectionView connection);

    /**
     * Grava o que o provedor devolveu, só numa conexão ainda pendente.
     *
     * @param providerRef pode ser nula
     * @param credential  pode ser nula
     * @return {@code false} quando a conexão já não está pendente, e nada muda
     */
    boolean saveStart(UUID id, String providerRef, EncryptedCredential credential, Instant when);

    /** @return {@code false} quando a conexão já não está em {@code from}, e nada muda */
    boolean changeStatus(UUID id, ConnectionStatus from, ConnectionStatus to, String reason, Instant when);

    Optional<ConnectionView> find(UUID userId, UUID id);

    Pagina<ConnectionView> list(UUID userId, ConnectionStatus status, PedidoDePagina page);
}
