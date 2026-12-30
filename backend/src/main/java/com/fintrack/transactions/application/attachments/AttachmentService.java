package com.fintrack.transactions.application.attachments;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConteudoGrandeException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.transactions.domain.attachments.AttachmentName;
import com.fintrack.transactions.domain.attachments.AttachmentType;
import com.github.f4b6a3.uuid.UuidCreator;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Disco e banco não têm transação comum, e a ordem é a defesa: no envio o arquivo é gravado antes da linha e apagado se
 * qualquer passo falha, o commit inclusive; na exclusão o arquivo só sai depois do commit.
 */
public final class AttachmentService implements Attachments {

    private static final Logger LOG = LoggerFactory.getLogger(AttachmentService.class);

    private static final int TETO_POR_TRANSACAO = 5;
    private static final String ENTIDADE = "attachment";

    private final AttachmentStore linhas;
    private final AttachmentStorage disco;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations banco;

    public AttachmentService(AttachmentStore linhas, AttachmentStorage disco, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations banco) {
        this.linhas = Objects.requireNonNull(linhas);
        this.disco = Objects.requireNonNull(disco);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.banco = Objects.requireNonNull(banco);
    }

    @Override
    public Attachment add(UUID userId, UUID transactionId, String sentName, byte[] bytes, String ip) {
        AttachmentType tipo = AttachmentType.detect(bytes)
                .orElseThrow(() -> new CampoInvalidoException("file", "validation.anexo"));
        Instant agora = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Attachment anexo = new Attachment(UuidCreator.getTimeOrderedEpoch(agora), transactionId,
                AttachmentName.clean(sentName, tipo), tipo.contentType(), bytes.length, agora);
        byte[] resumo = sha256(bytes);
        AtomicBoolean gravado = new AtomicBoolean();
        try {
            return banco.execute(status -> {
                if (!linhas.lockTransaction(userId, transactionId)) {
                    throw new RecursoNaoEncontradoException();
                }
                if (linhas.count(userId, transactionId) >= TETO_POR_TRANSACAO) {
                    throw new ConteudoGrandeException();
                }
                disco.save(userId, anexo.id(), new ByteArrayInputStream(bytes));
                gravado.set(true);
                linhas.insert(userId, anexo, resumo);
                registrar(userId, "ATTACHMENT_ADDED", transactionId, anexo.id(), ip);
                return anexo;
            });
        } catch (RuntimeException | Error falha) {
            if (gravado.get()) {
                apagarArquivo(userId, anexo.id());
            }
            throw falha;
        }
    }

    @Override
    public List<Attachment> list(UUID userId, UUID transactionId) {
        if (!linhas.transactionExists(userId, transactionId)) {
            throw new RecursoNaoEncontradoException();
        }
        return linhas.list(userId, transactionId);
    }

    @Override
    public Content open(UUID userId, UUID transactionId, UUID id) {
        Attachment anexo = linhas.find(userId, transactionId, id).orElseThrow(RecursoNaoEncontradoException::new);
        byte[] bytes = disco.read(userId, id).orElseThrow(() -> new ServicoIndisponivelException(
                new FileNotFoundException("arquivo do anexo " + id + " ausente")));
        return new Content(anexo, bytes);
    }

    @Override
    public void delete(UUID userId, UUID transactionId, UUID id, String ip) {
        banco.executeWithoutResult(status -> {
            if (!linhas.softDelete(userId, transactionId, id, clock.instant())) {
                throw new RecursoNaoEncontradoException();
            }
            registrar(userId, "ATTACHMENT_DELETED", transactionId, id, ip);
        });
        apagarArquivo(userId, id);
    }

    /** A linha já não vale: o arquivo que não sai só fica no log. */
    private void apagarArquivo(UUID userId, UUID id) {
        try {
            disco.delete(userId, id);
        } catch (ServicoIndisponivelException e) {
            LOG.error("Arquivo do anexo {} ficou no disco", id, e);
        }
    }

    private void registrar(UUID ator, String acao, UUID transactionId, UUID id, String ip) {
        trilha.registrar(new EventoDeAuditoria(ator, acao, ENTIDADE, id, ip,
                Map.of("transactionId", transactionId.toString())));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 ausente", e);
        }
    }
}
