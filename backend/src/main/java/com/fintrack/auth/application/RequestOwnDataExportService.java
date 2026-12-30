package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.RequestOwnDataExport;
import com.fintrack.auth.application.port.in.RequestOwnDataExportCommand;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.RequestDataExportCommand;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.util.Objects;
import java.util.UUID;

/**
 * Pede a exportação dos dados de quem está autenticado, conferida a senha atual: um access token roubado não baixa tudo.
 *
 * <p>A senha é conferida com o mesmo orçamento de tentativas da troca de senha e da exclusão. A contagem só é liberada depois
 * de o pedido voltar, já confirmado. Se a senha mudar entre a conferência e o pedido, {@code users} recusa, e a tentativa
 * conta como erro.
 */
public final class RequestOwnDataExportService implements RequestOwnDataExport {

    static final String ACAO_RECUSA = "DATA_EXPORT_DENIED";
    static final String ACAO_BLOQUEIO = "DATA_EXPORT_BLOCKED";

    private final OwnPassword senhas;
    private final RequestDataExport exportacao;
    private final BloqueioDeLogin bloqueio;
    private final TrilhaDeAuditoria trilha;

    public RequestOwnDataExportService(OwnPassword senhas, RequestDataExport exportacao, BloqueioDeLogin bloqueio,
            TrilhaDeAuditoria trilha) {
        this.senhas = Objects.requireNonNull(senhas);
        this.exportacao = Objects.requireNonNull(exportacao);
        this.bloqueio = Objects.requireNonNull(bloqueio);
        this.trilha = Objects.requireNonNull(trilha);
    }

    @Override
    public DataExport request(RequestOwnDataExportCommand comando) {
        UUID usuario = comando.usuario();
        String chave = "troca-de-senha:" + usuario;
        Reserva reserva = bloqueio.reservar(chave);
        if (!reserva.permitida()) {
            throw new LimiteExcedidoException(reserva.espera());
        }
        VerifiedUser conferido = senhas.check(usuario, comando.currentPassword())
                .orElseThrow(() -> recusar(comando, reserva));
        DataExport pedido = exportacao.request(
                new RequestDataExportCommand(usuario, conferido.carimbo(), comando.ip()));
        bloqueio.liberar(chave);
        return pedido;
    }

    private SenhaAtualIncorretaException recusar(RequestOwnDataExportCommand comando, Reserva reserva) {
        auditar(ACAO_RECUSA, comando);
        if (reserva.bloqueiaSeFalhar()) {
            auditar(ACAO_BLOQUEIO, comando);
        }
        return new SenhaAtualIncorretaException();
    }

    private void auditar(String acao, RequestOwnDataExportCommand comando) {
        trilha.registrar(new EventoDeAuditoria(comando.usuario(), acao, LoginService.TIPO_DA_ENTIDADE,
                comando.usuario(), comando.ip(), null));
    }
}
