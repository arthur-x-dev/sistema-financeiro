package com.fintrack.users.application.port.in;

import java.util.Set;

/** O pedido de cadastro. O {@code toString()} não traz a senha (vai a log e a mensagem de exceção por engano). */
public record RegisterUserCommand(String email, String password, String displayName, Set<ConsentPurpose> consents,
                                  String ip) {

    public RegisterUserCommand {
        consents = consents == null ? null : Set.copyOf(consents);
    }

    @Override
    public String toString() {
        return "RegisterUserCommand[consents=" + consents + "]";
    }
}
