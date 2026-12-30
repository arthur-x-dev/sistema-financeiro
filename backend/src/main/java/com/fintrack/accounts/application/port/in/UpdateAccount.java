package com.fintrack.accounts.application.port.in;

/** Edita na versão esperada. Versão velha é conflito; conta que não se vê é recurso não encontrado. */
public interface UpdateAccount {

    AccountView update(UpdateAccountCommand command);
}
