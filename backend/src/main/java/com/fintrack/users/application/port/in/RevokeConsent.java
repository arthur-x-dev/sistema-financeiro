package com.fintrack.users.application.port.in;

/** Porta de entrada da revogação de um consentimento. */
public interface RevokeConsent {

    /**
     * @throws com.fintrack.shared.problem.ConflitoException se a conta não existe sem essa finalidade
     * @throws com.fintrack.shared.problem.RecursoNaoEncontradoException se não há consentimento vigente
     */
    void revoke(RevokeConsentCommand comando);
}
