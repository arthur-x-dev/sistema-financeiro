package com.fintrack.accounts.application.port.in;

/** O saldo nasce igual à abertura. Campo de cartão fora de cartão e instituição inexistente são recusados. */
public interface CreateAccount {

    AccountView create(CreateAccountCommand command);
}
