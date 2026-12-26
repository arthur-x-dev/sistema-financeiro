package com.fintrack.users.application.port.in;

/** Porta de entrada da concessão de um consentimento. */
public interface GrantConsent {

    /**
     * Repetir a mesma versão não grava nada; uma versão nova encerra a anterior.
     *
     * @throws com.fintrack.shared.problem.ConflitoException se a versão não é a vigente
     */
    GrantResult grant(GrantConsentCommand comando);
}
