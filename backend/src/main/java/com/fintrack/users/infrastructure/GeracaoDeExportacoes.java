package com.fintrack.users.infrastructure;

import com.fintrack.users.application.port.in.ProcessDataExports;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** O job da exportação: uma instância por vez, no cron de {@code fintrack.exportacao.cron}. */
public class GeracaoDeExportacoes {

    private final ProcessDataExports processo;

    public GeracaoDeExportacoes(ProcessDataExports processo) {
        this.processo = processo;
    }

    @Scheduled(cron = "${fintrack.exportacao.cron}", zone = "UTC")
    @SchedulerLock(name = "exportacao-de-dados", lockAtMostFor = "PT10M", lockAtLeastFor = "PT10S")
    public void gerar() {
        processo.process();
    }
}
