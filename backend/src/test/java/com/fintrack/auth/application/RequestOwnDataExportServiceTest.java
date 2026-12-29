package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.auth.application.port.in.RequestOwnDataExportCommand;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;

/** M-0034, pedir a exportação exige a senha atual, com o mesmo orçamento de tentativas da troca e da exclusão. */
@Tag("seguranca")
@Tag("lgpd")
class RequestOwnDataExportServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String IP = "203.0.113.7";
    /** A mesma da troca de senha e da exclusão: um só orçamento de palpites por usuário. */
    private static final String CHAVE = "troca-de-senha:" + ANA;
    private static final DataExport PENDENTE = new DataExport(UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c"),
            DataExportStatus.PENDING, Instant.parse("2026-03-04T05:06:07Z"), null, null, null);

    private final OwnPassword senhas = mock(OwnPassword.class);
    private final RequestDataExport exportacao = mock(RequestDataExport.class);
    private final BloqueioDeLogin bloqueio = mock(BloqueioDeLogin.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);

    private final RequestOwnDataExportService servico =
            new RequestOwnDataExportService(senhas, exportacao, bloqueio, trilha);

    private void tentativaPermitida(boolean bloqueiaSeFalhar) {
        when(bloqueio.reservar(CHAVE)).thenReturn(new Reserva(Duration.ZERO, bloqueiaSeFalhar));
    }

    private void senhaConfere() {
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.of(new VerifiedUser(ANA, List.of("USER"), "test-carimbo")));
    }

    private static RequestOwnDataExportCommand comando() {
        return new RequestOwnDataExportCommand(ANA, SENHA, IP);
    }

    @Test
    void deve_conferir_a_senha_pedir_o_export_com_o_carimbo_e_so_entao_liberar_a_contagem() {
        // prova: a ordem do pedido · mata: pedir antes de conferir; liberar antes do pedido; contagem nunca liberada;
        // carimbo que não é o conferido; resposta que não é a de users
        tentativaPermitida(false);
        senhaConfere();
        when(exportacao.request(new RequestDataExportCommand(ANA, "test-carimbo", IP))).thenReturn(PENDENTE);

        assertThat(servico.request(comando())).isSameAs(PENDENTE);

        InOrder ordem = inOrder(bloqueio, senhas, exportacao);
        ordem.verify(bloqueio).reservar(CHAVE);
        ordem.verify(senhas).check(ANA, SENHA);
        ordem.verify(exportacao).request(new RequestDataExportCommand(ANA, "test-carimbo", IP));
        ordem.verify(bloqueio).liberar(CHAVE);
        verifyNoInteractions(trilha);
    }

    @Test
    void deve_recusar_e_auditar_sem_pedir_nada_quando_a_senha_esta_errada() {
        // prova: access token roubado não baixa os dados · mata: senha não conferida; recusa sem trilha; liberar
        tentativaPermitida(false);
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.request(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(trilha).registrar(new EventoDeAuditoria(ANA, "DATA_EXPORT_DENIED", "user", ANA, IP, null));
        verify(trilha, never()).registrar(new EventoDeAuditoria(ANA, "DATA_EXPORT_BLOCKED", "user", ANA, IP, null));
        verifyNoInteractions(exportacao);
        verify(bloqueio, never()).liberar(any());
    }

    @Test
    void deve_auditar_tambem_o_bloqueio_quando_o_erro_o_atinge() {
        // prova: o bloqueio aparece na trilha · mata: bloqueiaSeFalhar ignorado
        tentativaPermitida(true);
        when(senhas.check(ANA, SENHA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.request(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(trilha).registrar(new EventoDeAuditoria(ANA, "DATA_EXPORT_DENIED", "user", ANA, IP, null));
        verify(trilha).registrar(new EventoDeAuditoria(ANA, "DATA_EXPORT_BLOCKED", "user", ANA, IP, null));
    }

    @Test
    void deve_recusar_com_429_sem_conferir_a_senha_quando_as_tentativas_estao_bloqueadas() {
        // prova: não há oráculo de senha sem limite · mata: conferir antes de reservar; reserva ignorada
        when(bloqueio.reservar(CHAVE)).thenReturn(new Reserva(Duration.ofSeconds(60), false));

        assertThatThrownBy(() -> servico.request(comando())).isInstanceOf(LimiteExcedidoException.class);

        verifyNoInteractions(senhas, exportacao, trilha);
    }

    @Test
    void deve_contar_como_erro_quando_a_senha_mudou_depois_de_conferida() {
        // prova: como na troca e na exclusão, a senha que já não vale gasta a tentativa · mata: liberar em finally
        tentativaPermitida(false);
        senhaConfere();
        when(exportacao.request(any())).thenThrow(new SenhaAtualIncorretaException());

        assertThatThrownBy(() -> servico.request(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        verify(bloqueio, never()).liberar(any());
    }

    @Test
    void deve_manter_a_contagem_quando_outra_falha_vem_depois_da_senha_certa() {
        // prova: só o pedido aceito libera · mata: liberar em finally
        tentativaPermitida(false);
        senhaConfere();
        when(exportacao.request(any())).thenThrow(new DataAccessResourceFailureException("test-banco-fora"));

        assertThatThrownBy(() -> servico.request(comando())).isInstanceOf(DataAccessResourceFailureException.class);

        verify(bloqueio, never()).liberar(any());
        verifyNoInteractions(trilha);
    }

    @Test
    void nao_deve_imprimir_a_senha_nem_o_ip_no_comando() {
        // prova: nada sensível por toString · mata: o toString do record
        assertThat(comando().toString()).doesNotContain(SENHA, IP).contains(ANA.toString());
    }
}
