package com.fintrack.shared.outbox;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** Os jobs do outbox: o relay e o expurgo, cada um com o seu lock, para um não esperar o outro. */
public class PublicacaoDoOutbox {

    private final OutboxRelay relay;

    public PublicacaoDoOutbox(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(cron = "${fintrack.outbox.cron}", zone = "UTC")
    @SchedulerLock(name = "relay-do-outbox", lockAtMostFor = "PT5M")
    public void publicar() {
        relay.publishPending();
    }

    @Scheduled(cron = "${fintrack.outbox.expurgo-cron}", zone = "UTC")
    @SchedulerLock(name = "expurgo-do-outbox", lockAtMostFor = "PT10M")
    public void expurgar() {
        relay.purgePublished();
    }
}
