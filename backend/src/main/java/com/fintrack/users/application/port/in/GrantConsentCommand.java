package com.fintrack.users.application.port.in;

import java.util.UUID;

/** A concessão, com a versão da política que a pessoa viu; o IP fica fora do {@code toString()}. */
public record GrantConsentCommand(UUID usuario, ConsentPurpose purpose, String policyVersion, String ip) {

    @Override
    public String toString() {
        return "GrantConsentCommand[usuario=" + usuario + ", purpose=" + purpose + "]";
    }
}
