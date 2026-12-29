package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.in.PurgeDeletedAccounts;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** O job do expurgo das contas: uma instância por vez, no cron de {@code fintrack.expurgo-de-contas.cron}. */
public class ExpurgoDeContas {

    private final PurgeDeletedAccounts expurgo;

    ExpurgoDeContas(PurgeDeletedAccounts expurgo) {
        this.expurgo = expurgo;
    }

    @Scheduled(cron = "${fintrack.expurgo-de-contas.cron}", zone = "UTC")
    @SchedulerLock(name = "expurgo-de-contas", lockAtMostFor = "PT30M")
    public void expurgar() {
        expurgo.purge();
    }
}
