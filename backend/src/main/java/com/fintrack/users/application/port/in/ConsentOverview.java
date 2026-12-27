package com.fintrack.users.application.port.in;

import java.util.List;

/** A versão vigente da política e a situação de todas as finalidades. */
public record ConsentOverview(String currentPolicyVersion, List<ConsentState> consents) {

    public ConsentOverview {
        consents = List.copyOf(consents);
    }
}
