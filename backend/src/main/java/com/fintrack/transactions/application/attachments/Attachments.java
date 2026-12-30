package com.fintrack.transactions.application.attachments;

import java.util.List;
import java.util.UUID;

/**
 * Anexar, listar, baixar e apagar os comprovantes de uma transação da própria pessoa. A transação ou o anexo de outra
 * pessoa, de outra transação ou excluído responde como o que não existe.
 */
public interface Attachments {

    /** Os bytes de um comprovante e a linha dele. */
    record Content(Attachment attachment, byte[] bytes) {

        public Content {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public String toString() {
            return "Content[attachment=" + attachment + "]";
        }
    }

    /** {@code sentName} é o nome como veio; o tipo sai dos bytes. */
    Attachment add(UUID userId, UUID transactionId, String sentName, byte[] bytes, String ip);

    List<Attachment> list(UUID userId, UUID transactionId);

    Content open(UUID userId, UUID transactionId, UUID id);

    void delete(UUID userId, UUID transactionId, UUID id, String ip);
}
