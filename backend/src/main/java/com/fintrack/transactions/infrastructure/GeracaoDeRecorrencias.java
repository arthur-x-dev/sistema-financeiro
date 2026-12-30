package com.fintrack.transactions.infrastructure;

import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** O job das recorrências: uma instância por vez, no cron de {@code fintrack.recorrencias.cron}. */
public class GeracaoDeRecorrencias {

    private final GenerateDueTransactions geracao;

    GeracaoDeRecorrencias(GenerateDueTransactions geracao) {
        this.geracao = geracao;
    }

    @Scheduled(cron = "${fintrack.recorrencias.cron}", zone = "UTC")
    @SchedulerLock(name = "geracao-de-recorrencias", lockAtMostFor = "PT30M")
    public void gerar() {
        geracao.generateDue();
    }
}
