package com.fintrack.users.application;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.users.application.port.in.UpdateProfile;
import com.fintrack.users.application.port.in.UpdateProfileCommand;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionOperations;

/** Edita o próprio perfil. A trilha guarda quais campos mudaram, nunca os valores. */
public final class UpdateProfileService implements UpdateProfile {

    static final String ACAO = "PROFILE_UPDATED";

    private final UserStore usuarios;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;

    public UpdateProfileService(UserStore usuarios, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
    }

    @Override
    public UserProfile update(UpdateProfileCommand comando) {
        return transacao.execute(status -> editar(comando));
    }

    private UserProfile editar(UpdateProfileCommand comando) {
        UserProfile gravado = usuarios.atualizarPerfil(comando.usuario(), comando.versaoEsperada(),
                comando.displayName(), comando.locale(), comando.timezone(), clock.instant())
                .orElseThrow(() -> recusaDe(comando));
        trilha.registrar(new EventoDeAuditoria(comando.usuario(), ACAO, "user", comando.usuario(), comando.ip(),
                Map.of("fields", camposDe(comando))));
        return gravado;
    }

    /** Nada foi gravado: ou a versão ficou para trás, ou a conta deixou de valer depois da autenticação. */
    private RuntimeException recusaDe(UpdateProfileCommand comando) {
        return usuarios.buscarPerfil(comando.usuario()).isPresent() ? new ConflitoException()
                : new NaoAutenticadoException();
    }

    private static List<String> camposDe(UpdateProfileCommand comando) {
        List<String> campos = new ArrayList<>();
        if (comando.displayName() != null) {
            campos.add("displayName");
        }
        if (comando.locale() != null) {
            campos.add("locale");
        }
        if (comando.timezone() != null) {
            campos.add("timezone");
        }
        return campos;
    }
}
