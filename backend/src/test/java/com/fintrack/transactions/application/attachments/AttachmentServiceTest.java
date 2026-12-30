package com.fintrack.transactions.application.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static com.fintrack.testsupport.BytesDeAnexo.png;
import static com.fintrack.testsupport.BytesDeAnexo.texto;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConteudoGrandeException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0057: a ordem entre o banco e o disco. A falha depois de gravar apaga o arquivo; apagar espera o commit. */
class AttachmentServiceTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");
    private static final String IP = "203.0.113.7";

    private final UUID dono = UUID.randomUUID();
    private final UUID transacao = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private final Attachment anexo = new Attachment(id, transacao, "nota.pdf", "application/pdf", 10, AGORA);

    private final AttachmentStore linhas = mock(AttachmentStore.class);
    private final AttachmentStorage disco = mock(AttachmentStorage.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
    private final StringBuilder passos = new StringBuilder();
    private boolean commitFalha;

    private final TransactionOperations banco = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            passos.append("[");
            T resultado = acao.doInTransaction(null);
            if (commitFalha) {
                throw new IllegalStateException("test-commit");
            }
            passos.append("]");
            return resultado;
        }
    };

    private final AttachmentService servico =
            new AttachmentService(linhas, disco, trilha, Clock.fixed(AGORA, ZoneOffset.UTC), banco);

    @BeforeEach
    void preparar() {
        when(linhas.lockTransaction(dono, transacao)).thenReturn(true);
        when(linhas.transactionExists(dono, transacao)).thenReturn(true);
    }

    private Attachment anexar(byte[] bytes) {
        return servico.add(dono, transacao, "../x/nota.pdf", bytes, IP);
    }

    private EventoDeAuditoria auditado() {
        ArgumentCaptor<EventoDeAuditoria> evento = ArgumentCaptor.forClass(EventoDeAuditoria.class);
        verify(trilha).registrar(evento.capture());
        return evento.getValue();
    }

    // prova: trava, conta, grava o arquivo e só então a linha, com o tipo dos bytes, o nome limpo e o sha256 · mata:
    // tipo pelo nome; nome cru; contar antes de travar; linha antes do arquivo; sha256 de outra coisa
    @Test
    void deve_travar_contar_gravar_o_arquivo_e_depois_a_linha() throws NoSuchAlgorithmException {
        Attachment criado = anexar(png());

        assertThat(criado).isEqualTo(new Attachment(criado.id(), transacao, "nota.pdf", "image/png", png().length, AGORA));
        InOrder ordem = inOrder(linhas, disco);
        ordem.verify(linhas).lockTransaction(dono, transacao);
        ordem.verify(linhas).count(dono, transacao);
        ordem.verify(disco).save(org.mockito.ArgumentMatchers.eq(dono), org.mockito.ArgumentMatchers.eq(criado.id()),
                any(InputStream.class));
        ArgumentCaptor<byte[]> resumo = ArgumentCaptor.forClass(byte[].class);
        ordem.verify(linhas).insert(org.mockito.ArgumentMatchers.eq(dono), org.mockito.ArgumentMatchers.eq(criado),
                resumo.capture());
        assertThat(resumo.getValue()).isEqualTo(MessageDigest.getInstance("SHA-256").digest(png()));
        assertThat(auditado().acao()).isEqualTo("ATTACHMENT_ADDED");
        assertThat(auditado().idDaEntidade()).isEqualTo(criado.id());
        assertThat(String.valueOf(auditado().detalhes())).doesNotContain("nota");
        assertThat(criado.toString()).doesNotContain("nota");
    }

    // prova: vazio e tipo fora da lista são 400 no campo, sem tocar em nada · mata: aceitar vazio; gravar e conferir depois
    @Test
    void deve_recusar_no_campo_file_o_vazio_e_o_tipo_nao_aceito() {
        for (byte[] ruim : new byte[][] {new byte[0], texto("<svg/>")}) {
            assertThatThrownBy(() -> anexar(ruim)).isInstanceOfSatisfying(CampoInvalidoException.class,
                    e -> assertThat(e.campo()).isEqualTo("file"));
        }
        verifyNoInteractions(linhas, disco, trilha);
    }

    // prova: transação que não é da pessoa é 404 sem arquivo · mata: gravar antes de conferir
    @Test
    void deve_responder_nao_encontrado_sem_gravar_quando_a_transacao_nao_e_da_pessoa() {
        when(linhas.lockTransaction(dono, transacao)).thenReturn(false);

        assertThatThrownBy(() -> anexar(pdf())).isInstanceOf(RecursoNaoEncontradoException.class);

        verifyNoInteractions(disco, trilha);
    }

    // prova: o teto é 5 · mata: «> 5»; 4
    @Test
    void deve_aceitar_o_quinto_e_recusar_o_sexto() {
        when(linhas.count(dono, transacao)).thenReturn(4, 5);

        anexar(pdf());
        assertThatThrownBy(() -> anexar(pdf())).isInstanceOf(ConteudoGrandeException.class);

        verify(disco).save(any(), any(), any());
    }

    // prova: disco que falha não deixa linha · mata: inserir antes de gravar; engolir a falha
    @Test
    void deve_nao_inserir_a_linha_quando_o_disco_falha() {
        doThrow(new ServicoIndisponivelException(new RuntimeException("test"))).when(disco).save(any(), any(), any());

        assertThatThrownBy(() -> anexar(pdf())).isInstanceOf(ServicoIndisponivelException.class);

        verify(linhas, never()).insert(any(), any(), any());
        verifyNoInteractions(trilha);
    }

    // prova: falha na linha, na trilha ou no commit apaga o arquivo gravado · mata: sem compensação; compensação só
    // dentro do callback (não vê o commit)
    @Test
    void deve_apagar_o_arquivo_quando_o_banco_falha_depois_dele() {
        doThrow(new IllegalStateException("test-insert")).when(linhas).insert(any(), any(), any());
        assertThatThrownBy(() -> anexar(pdf())).hasMessage("test-insert");
        ArgumentCaptor<UUID> gravado = ArgumentCaptor.forClass(UUID.class);
        verify(disco).save(any(), gravado.capture(), any());
        verify(disco).delete(dono, gravado.getValue());

        org.mockito.Mockito.reset(disco);
        org.mockito.Mockito.doNothing().when(linhas).insert(any(), any(), any());
        commitFalha = true;
        assertThatThrownBy(() -> anexar(pdf())).hasMessage("test-commit");
        verify(disco).save(any(), gravado.capture(), any());
        verify(disco).delete(dono, gravado.getValue());
    }

    // prova: o Error depois do arquivo gravado também o apaga · mata: compensação só para RuntimeException
    @Test
    void deve_apagar_o_arquivo_quando_a_falha_e_um_error() {
        doThrow(new AssertionError("test-error")).when(linhas).insert(any(), any(), any());

        assertThatThrownBy(() -> anexar(pdf())).hasMessage("test-error");

        verify(disco).delete(org.mockito.ArgumentMatchers.eq(dono), any(UUID.class));
    }

    // prova: o arquivo só sai depois do commit · mata: apagar dentro da transação; apagar e a linha ficar no rollback
    @Test
    void deve_apagar_o_arquivo_so_depois_do_commit_e_registrar_a_exclusao() {
        when(linhas.softDelete(dono, transacao, id, AGORA)).thenReturn(true);
        org.mockito.Mockito.doAnswer(c -> passos.append("disco")).when(disco).delete(dono, id);

        servico.delete(dono, transacao, id, IP);

        assertThat(passos.toString()).isEqualTo("[]disco");
        assertThat(auditado().acao()).isEqualTo("ATTACHMENT_DELETED");

        commitFalha = true;
        org.mockito.Mockito.clearInvocations(disco);
        assertThatThrownBy(() -> servico.delete(dono, transacao, id, IP)).hasMessage("test-commit");
        verifyNoInteractions(disco);
    }

    // prova: depois do commit, o disco que falha não desfaz a exclusão · mata: 503 num anexo que já saiu
    @Test
    void deve_concluir_a_exclusao_quando_so_o_arquivo_nao_sai() {
        when(linhas.softDelete(dono, transacao, id, AGORA)).thenReturn(true);
        doThrow(new ServicoIndisponivelException(new RuntimeException("test"))).when(disco).delete(dono, id);

        servico.delete(dono, transacao, id, IP);
    }

    // prova: 404 sem tocar no disco · mata: apagar o arquivo pelo id sem a linha da pessoa (IDOR no disco)
    @Test
    void deve_responder_nao_encontrado_sem_tocar_no_disco_quando_o_anexo_nao_e_da_pessoa() {
        when(linhas.find(dono, transacao, id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.delete(dono, transacao, id, IP))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.open(dono, transacao, id)).isInstanceOf(RecursoNaoEncontradoException.class);

        verifyNoInteractions(disco, trilha);
    }

    // prova: listar de transação alheia é 404, não lista vazia · mata: lista direta sem conferir a transação
    @Test
    void deve_responder_nao_encontrado_ao_listar_a_transacao_que_nao_e_da_pessoa() {
        when(linhas.transactionExists(dono, transacao)).thenReturn(false);

        assertThatThrownBy(() -> servico.list(dono, transacao)).isInstanceOf(RecursoNaoEncontradoException.class);
    }

    // prova: arquivo que sumiu é indisponibilidade, com log, não corpo vazio · mata: 200 com zero bytes; NoSuchElement
    @Test
    void deve_acusar_indisponibilidade_quando_a_linha_existe_e_o_arquivo_nao() {
        when(linhas.find(dono, transacao, id)).thenReturn(Optional.of(anexo));
        when(disco.read(dono, id)).thenReturn(Optional.empty(), Optional.of(pdf()));

        assertThatThrownBy(() -> servico.open(dono, transacao, id)).isInstanceOf(ServicoIndisponivelException.class);
        assertThat(servico.open(dono, transacao, id).attachment()).isEqualTo(anexo);
    }
}
