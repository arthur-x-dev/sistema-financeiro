package com.fintrack.transactions.infrastructure;

import com.fintrack.transactions.application.port.in.PostDueTransactions;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** O job da efetivação do que venceu: uma instância por vez, no cron de {@code fintrack.efetivacao.cron}. */
public class EfetivacaoDeTransacoes {

    private final PostDueTransactions efetivacao;

    EfetivacaoDeTransacoes(PostDueTransactions efetivacao) {
        this.efetivacao = efetivacao;
    }

    @Scheduled(cron = "${fintrack.efetivacao.cron}", zone = "UTC")
    @SchedulerLock(name = "efetivacao-de-transacoes", lockAtMostFor = "PT30M")
    public void efetivar() {
        efetivacao.postDue();
    }
}
