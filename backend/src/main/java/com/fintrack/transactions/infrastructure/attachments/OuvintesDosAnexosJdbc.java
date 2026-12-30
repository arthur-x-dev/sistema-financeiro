package com.fintrack.transactions.infrastructure.attachments;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import com.fintrack.transactions.application.attachments.AttachmentStore;
import com.fintrack.users.domain.event.AccountPurging;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** O expurgo da conta: as linhas na transação de quem publica, os arquivos só depois do commit. */
class OuvintesDosAnexosJdbc {

    private static final Logger LOG = LoggerFactory.getLogger(OuvintesDosAnexosJdbc.class);

    private final AttachmentStore linhas;
    private final AttachmentStorage disco;

    OuvintesDosAnexosJdbc(AttachmentStore linhas, AttachmentStorage disco) {
        this.linhas = linhas;
        this.disco = disco;
    }

    /** Antes das transações: a chave estrangeira é {@code restrict}. */
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        UUID dono = evento.userId();
        linhas.purge(dono);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    disco.deleteAll(dono);
                } catch (ServicoIndisponivelException e) {
                    LOG.error("Arquivos de anexo da conta expurgada {} ficaram no disco", dono, e);
                }
            }
        });
    }
}
