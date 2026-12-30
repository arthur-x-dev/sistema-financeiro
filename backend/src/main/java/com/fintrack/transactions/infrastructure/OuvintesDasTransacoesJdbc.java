package com.fintrack.transactions.infrastructure;

import com.fintrack.accounts.domain.event.AccountDeleted;
import com.fintrack.categories.domain.event.CategoryDeleted;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.users.domain.event.AccountPurging;
import java.time.Clock;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * O que {@code transactions} faz quando outro módulo apaga algo que ela aponta (D9 da Fase 2), na thread e na transação
 * de quem publica: a falha aqui desfaz tudo.
 */
class OuvintesDasTransacoesJdbc {

    private final TransactionStore transacoes;
    private final Clock clock;

    OuvintesDasTransacoesJdbc(TransactionStore transacoes, Clock clock) {
        this.transacoes = transacoes;
        this.clock = clock;
    }

    /** A conta com transação viva não se exclui. Quem publica já travou a linha dela, e nenhum lançamento está no meio. */
    @EventListener
    public void aoExcluirConta(AccountDeleted evento) {
        if (transacoes.existsInAccount(evento.userId(), evento.accountId())) {
            throw new ConflitoException();
        }
    }

    /**
     * Antes das regras da categoria: a linha da transação vem antes da regra na ordem de trava, como na correção, e a
     * ordem inversa dá deadlock.
     */
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @EventListener
    public void aoExcluirCategoria(CategoryDeleted evento) {
        transacoes.uncategorize(evento.userId(), evento.categoryId(), clock.instant());
    }

    /**
     * Antes de {@code accounts} e {@code categories}, e depois dos anexos, que apontam a transação: as chaves
     * estrangeiras são {@code restrict}.
     */
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        transacoes.purge(evento.userId());
    }
}
