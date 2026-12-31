package com.fintrack.integrations.domain;

/** Em que pé está um aviso recebido do provedor. {@code PROCESSED} e {@code IGNORED} são finais. */
public enum WebhookStatus {
    RECEIVED,
    PUBLISHED,
    PROCESSED,
    FAILED,
    IGNORED
}
