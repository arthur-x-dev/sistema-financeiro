package com.fintrack.shared.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Publica o que está pendente no outbox, ao menos uma vez: a linha só é marcada depois da confirmação do broker, e
 * quem cai entre as duas coisas publica de novo.
 *
 * <p>Os logs levam o id da linha e a classe da falha, nunca a mensagem dela.
 */
public class OutboxRelay {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int LOTE = 100;
    private static final int SEM_RESPOSTA_SEGUIDAS = 3;
    private static final Duration RETENCAO = Duration.ofDays(7);

    private final OutboxStore store;
    private final MessagePublisher publisher;
    private final TransactionOperations transacoes;
    private final Clock clock;

    public OutboxRelay(OutboxStore store, MessagePublisher publisher, TransactionOperations transacoes, Clock clock) {
        this.store = store;
        this.publisher = publisher;
        this.transacoes = transacoes;
        this.clock = clock;
    }

    /**
     * Uma rodada: lotes de 100, cada um na sua transação, avançando a posição até acabar, para que uma linha que falha
     * sempre não segure as novas. Termina antes se não há broker.
     *
     * @return quantas linhas foram marcadas como publicadas
     */
    public int publishPending() {
        Rodada rodada = new Rodada();
        do {
            transacoes.executeWithoutResult(status -> publicarLote(rodada));
        } while (rodada.continua);
        return rodada.publicadas;
    }

    /** Apaga o que foi publicado há mais de 7 dias. */
    public int purgePublished() {
        return store.deletePublishedBefore(clock.instant().minus(RETENCAO));
    }

    private void publicarLote(Rodada rodada) {
        List<OutboxMessage> lote = store.lockPending(rodada.posicao, LOTE);
        rodada.continua = lote.size() == LOTE;
        for (OutboxMessage linha : lote) {
            rodada.posicao = linha;
            if (!publicar(linha, rodada)) {
                rodada.continua = false;
                return;
            }
        }
    }

    /** {@code false} quando a rodada deve terminar neste item. */
    private boolean publicar(OutboxMessage linha, Rodada rodada) {
        try {
            publisher.publish(linha);
            store.markPublished(linha.id(), clock.instant());
            rodada.publicadas++;
            rodada.semResposta = 0;
        } catch (BrokerUnavailableException e) {
            LOG.warn("outbox: broker indisponivel, rodada encerrada no item {} ({})", linha.id(), causa(e));
            return false;
        } catch (ConfirmTimeoutException e) {
            avisar(linha, e);
            rodada.semResposta++;
            return rodada.semResposta < SEM_RESPOSTA_SEGUIDAS;
        } catch (RuntimeException | Error e) {
            // Um Error de um item não pode parar os outros (M-0055).
            avisar(linha, e);
            rodada.semResposta = 0;
        }
        return true;
    }

    private static void avisar(OutboxMessage linha, Throwable falha) {
        LOG.warn("outbox: item {} segue pendente ({})", linha.id(), falha.getClass().getName());
    }

    private static String causa(Throwable falha) {
        Throwable causa = falha.getCause() == null ? falha : falha.getCause();
        return causa.getClass().getName();
    }

    private static final class Rodada {
        private OutboxMessage posicao;
        private boolean continua;
        private int publicadas;
        private int semResposta;
    }
}
