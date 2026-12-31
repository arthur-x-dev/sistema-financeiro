package com.fintrack.integrations.infrastructure.webhook;

import com.fintrack.integrations.application.port.in.PurgeWebhookEvents;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** A retenção dos avisos, numa instância por vez. */
class ExpurgoDosWebhooks {

    private final PurgeWebhookEvents expurgo;

    ExpurgoDosWebhooks(PurgeWebhookEvents expurgo) {
        this.expurgo = expurgo;
    }

    @Scheduled(cron = "${fintrack.integrations.webhook.purge-cron}", zone = "UTC")
    @SchedulerLock(name = "expurgo-dos-webhooks", lockAtMostFor = "PT10M")
    public void expurgar() {
        expurgo.purge();
    }
}
