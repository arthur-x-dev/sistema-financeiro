package com.fintrack.testsupport;

/**
 * Valores fixos que só existem na suíte (prefixo {@code test}: não são segredo de ninguém). A chave do HMAC do IP da
 * trilha de auditoria (M-0005) entra nos contextos de teste por {@code fintrack.audit.ip-hmac-key}; em produção ela vem
 * de {@code FINTRACK_AUDIT_IP_HMAC_KEY}. Tem mais de 32 caracteres porque a aplicação recusa chave menor.
 */
public final class ChavesDeTeste {

    /** Chave do HMAC do IP usada pelos contextos de teste. */
    public static final String AUDITORIA_IP_HMAC = "test-chave-hmac-do-ip-0123456789abcdef";

    /** Propriedade do contexto que carrega a chave acima. */
    public static final String PROPRIEDADE_AUDITORIA_IP_HMAC = "fintrack.audit.ip-hmac-key=" + AUDITORIA_IP_HMAC;

    private ChavesDeTeste() {
    }
}
