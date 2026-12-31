package com.fintrack.integrations.application.port.out;

import com.fintrack.integrations.domain.WebhookStatus;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A tabela dos avisos recebidos, na transação de quem chama. */
public interface WebhookStore {

    /** O que o consumidor precisa de um aviso guardado. */
    record Pending(String provider, VerifiedWebhook.Type type, String providerRef, WebhookStatus status,
            int attempts) {

        /** Sem a referência, que não vai a log. */
        @Override
        public String toString() {
            return "Pending[type=" + type + ", status=" + status + ", attempts=" + attempts + "]";
        }
    }

    /** @return {@code false} quando o provedor já tinha mandado este id, e nada muda */
    boolean insert(UUID id, String provider, VerifiedWebhook event, Instant receivedAt);

    /** Conta a tentativa e passa {@code RECEIVED} a {@code PUBLISHED}. Vazio: o aviso não existe. */
    Optional<Pending> startAttempt(UUID id);

    void link(UUID id, UUID connectionId, UUID userId);

    /** @param error nome da classe da falha, ou nulo */
    void finish(UUID id, WebhookStatus status, String error);

    int deleteReceivedBefore(Instant cutoff);
}
