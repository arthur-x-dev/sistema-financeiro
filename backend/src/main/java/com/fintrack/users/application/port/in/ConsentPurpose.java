package com.fintrack.users.application.port.in;

/**
 * As finalidades de consentimento, na ordem em que o usuário as vê. Sem as obrigatórias a conta não existe; as outras se
 * concedem e se revogam à parte, nunca no cadastro.
 */
public enum ConsentPurpose {
    TERMS(true),
    DATA_PROCESSING(true),
    BANK_SHARING(false);

    private final boolean mandatory;

    ConsentPurpose(boolean mandatory) {
        this.mandatory = mandatory;
    }

    public boolean mandatory() {
        return mandatory;
    }
}
