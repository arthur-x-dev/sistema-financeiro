package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.in.PurgeExpiredTokens;
import com.fintrack.auth.application.port.in.PurgeExpiredTokens.Expurgo;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** O job do expurgo: uma instância por vez, no cron de {@code fintrack.limpeza.cron}. */
public class LimpezaDeTokens {

    private static final Logger LOG = LoggerFactory.getLogger(LimpezaDeTokens.class);

    private final PurgeExpiredTokens expurgo;

    LimpezaDeTokens(PurgeExpiredTokens expurgo) {
        this.expurgo = expurgo;
    }

    @Scheduled(cron = "${fintrack.limpeza.cron}", zone = "UTC")
    @SchedulerLock(name = "limpeza-de-tokens", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void limpar() {
        Expurgo feito = expurgo.purge();
        LOG.info("expurgo de vencidos: {} access tokens revogados, {} refresh tokens, {} tokens de redefinicao",
                feito.acessosRevogados(), feito.refreshTokens(), feito.tokensDeSenha());
    }
}
