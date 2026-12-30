package com.fintrack.accounts.infrastructure;

import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.users.domain.event.AccountPurging;
import org.springframework.context.event.EventListener;

/** O que {@code accounts} apaga de um usuário expurgado, na thread e na transação de quem publica. */
public class ExpurgoDasContas {

    private final AccountStore contas;

    ExpurgoDasContas(AccountStore contas) {
        this.contas = contas;
    }

    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        contas.purge(evento.userId());
    }
}
