package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import com.fintrack.transactions.application.attachments.AttachmentStore;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * O job que termina de apagar os comprovantes de conta expurgada: uma instância por vez, no cron de
 * {@code fintrack.varredura-de-anexos.cron}. Pasta sem o expurgo registrado não é tocada.
 */
public class VarreduraDeAnexos {

    private static final Logger LOG = LoggerFactory.getLogger(VarreduraDeAnexos.class);

    /** Pastas apagadas por rodada; a que falha não conta. */
    private static final int TETO = 100;

    private final AttachmentStore linhas;
    private final AttachmentStorage disco;

    public VarreduraDeAnexos(AttachmentStore linhas, AttachmentStorage disco) {
        this.linhas = linhas;
        this.disco = disco;
    }

    @Scheduled(cron = "${fintrack.varredura-de-anexos.cron}", zone = "UTC")
    @SchedulerLock(name = "varredura-de-anexos")
    public void varrer() {
        List<UUID> donos = disco.owners();
        Set<UUID> expurgados = linhas.purged(donos);
        int apagadas = 0;
        for (UUID dono : donos) {
            if (apagadas < TETO && expurgados.contains(dono) && apagar(dono)) {
                apagadas++;
            }
        }
        if (apagadas > 0) {
            LOG.info("varredura de anexos: {} pastas de contas expurgadas apagadas", apagadas);
        }
    }

    private boolean apagar(UUID dono) {
        try {
            disco.deleteAll(dono);
            return true;
        } catch (ServicoIndisponivelException e) {
            LOG.error("Arquivos de anexo da conta expurgada {} ficaram no disco", dono, e);
            return false;
        }
    }
}
