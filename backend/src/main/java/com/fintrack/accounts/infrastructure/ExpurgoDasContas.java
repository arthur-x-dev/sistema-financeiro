package com.fintrack.accounts.infrastructure;

import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.users.domain.event.AccountPurging;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/** O que {@code accounts} apaga de um usuário expurgado, na thread e na transação de quem publica. */
public class ExpurgoDasContas {

    private final AccountStore contas;

    ExpurgoDasContas(AccountStore contas) {
        this.contas = contas;
    }

    /** Depois das transações, que apontam a conta, e antes das conexões, que ela aponta. */
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        contas.purge(evento.userId());
    }
}
