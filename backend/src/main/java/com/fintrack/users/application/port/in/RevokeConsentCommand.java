package com.fintrack.users.application.port.in;

import java.util.UUID;

/** A revogação; o IP fica fora do {@code toString()}. */
public record RevokeConsentCommand(UUID usuario, ConsentPurpose purpose, String ip) {

    @Override
    public String toString() {
        return "RevokeConsentCommand[usuario=" + usuario + ", purpose=" + purpose + "]";
    }
}
