package com.fintrack.integrations.application.port.in;

import com.fintrack.integrations.domain.port.Handoff;
import java.util.UUID;

/** Começa uma conexão bancária no provedor ligado. */
public interface StartConnection {

    /**
     * @throws com.fintrack.shared.problem.ConflitoException sem consentimento vigente, sem usuário ativo ou com outra
     *     conexão pendente
     * @throws com.fintrack.shared.problem.CampoInvalidoException com uma instituição que não existe
     * @throws com.fintrack.shared.problem.ServicoIndisponivelException sem agregador ou quando o provedor falha
     */
    Result start(Command command);

    record Command(UUID userId, UUID institutionId, String ip) {

        /** Sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", institutionId=" + institutionId + "]";
        }
    }

    /** O {@code handoff} só existe aqui: não é gravado. */
    record Result(ConnectionView connection, Handoff handoff) {
    }
}
