package com.fintrack.users.application;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.users.application.port.in.Consent;
import com.fintrack.users.application.port.in.ConsentOverview;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentState;
import com.fintrack.users.application.port.in.ConsentStatus;
import com.fintrack.users.application.port.in.GrantConsent;
import com.fintrack.users.application.port.in.GrantConsentCommand;
import com.fintrack.users.application.port.in.GrantResult;
import com.fintrack.users.application.port.in.ListConsents;
import com.fintrack.users.application.port.in.RevokeConsent;
import com.fintrack.users.application.port.in.RevokeConsentCommand;
import com.fintrack.users.application.port.out.ConsentStore;
import com.fintrack.users.domain.event.ConsentRevoked;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Os consentimentos do próprio usuário: um só vigente por finalidade, e o histórico fica como foi gravado. Conceder e revogar
 * travam a finalidade antes de ler, para dois pedidos juntos não gravarem dois vigentes nem revogarem duas vezes. O instante é
 * lido depois da trava: quem esperou não pode encerrar um consentimento antes da hora em que ele nasceu.
 */
public final class ConsentService implements ListConsents, GrantConsent, RevokeConsent {

    static final String ACAO_CONCESSAO = "CONSENT_GRANTED";
    static final String ACAO_REVOGACAO = "CONSENT_REVOKED";
    static final String TIPO_DA_ENTIDADE = "consent";

    private final ConsentStore consentimentos;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final ApplicationEventPublisher eventos;
    private final String versaoDaPolitica;

    public ConsentService(ConsentStore consentimentos, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao, ApplicationEventPublisher eventos, String versaoDaPolitica) {
        this.consentimentos = Objects.requireNonNull(consentimentos);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.eventos = Objects.requireNonNull(eventos);
        this.versaoDaPolitica = Objects.requireNonNull(versaoDaPolitica);
    }

    @Override
    public ConsentOverview list(UUID usuario) {
        List<Consent> gravados = consentimentos.ultimos(usuario);
        return new ConsentOverview(versaoDaPolitica, Arrays.stream(ConsentPurpose.values())
                .map(finalidade -> gravados.stream().filter(c -> c.purpose() == finalidade).findFirst()
                        .map(ConsentService::situacao)
                        .orElseGet(() -> new ConsentState(finalidade, ConsentStatus.NOT_GRANTED, null, null, null)))
                .toList());
    }

    @Override
    public GrantResult grant(GrantConsentCommand comando) {
        if (!versaoDaPolitica.equals(comando.policyVersion())) {
            // o texto que a pessoa viu não é o atual: gravar a versão do servidor registraria um aceite que não houve
            throw new ConflitoException();
        }
        return transacao.execute(status -> conceder(comando));
    }

    @Override
    public void revoke(RevokeConsentCommand comando) {
        if (comando.purpose().mandatory()) {
            throw new ConflitoException();
        }
        ConsentRevoked revogado = transacao.execute(status -> revogar(comando));
        // fora da transação: quem ouve já enxerga a revogação commitada
        eventos.publishEvent(revogado);
    }

    private GrantResult conceder(GrantConsentCommand comando) {
        consentimentos.travar(comando.usuario(), comando.purpose());
        Optional<Consent> vigente = consentimentos.buscarVigente(comando.usuario(), comando.purpose());
        if (vigente.isPresent() && versaoDaPolitica.equals(vigente.get().policyVersion())) {
            return new GrantResult(situacao(vigente.get()), false);
        }
        Instant agora = agora();
        vigente.ifPresent(antigo -> consentimentos.encerrar(antigo.id(), agora));
        Consent novo = new Consent(UuidCreator.getTimeOrderedEpoch(agora), comando.purpose(), versaoDaPolitica, agora,
                null);
        consentimentos.inserir(comando.usuario(), novo);
        Map<String, Object> detalhes = detalhesDe(novo);
        vigente.ifPresent(antigo -> detalhes.put("previousPolicyVersion", antigo.policyVersion()));
        auditar(ACAO_CONCESSAO, comando.usuario(), novo, comando.ip(), detalhes);
        return new GrantResult(situacao(novo), true);
    }

    private ConsentRevoked revogar(RevokeConsentCommand comando) {
        consentimentos.travar(comando.usuario(), comando.purpose());
        Consent vigente = consentimentos.buscarVigente(comando.usuario(), comando.purpose())
                .orElseThrow(RecursoNaoEncontradoException::new);
        Instant agora = agora();
        consentimentos.encerrar(vigente.id(), agora);
        auditar(ACAO_REVOGACAO, comando.usuario(), vigente, comando.ip(), detalhesDe(vigente));
        return new ConsentRevoked(comando.usuario(), comando.purpose().name(), agora);
    }

    /** Em microssegundos, o que o banco guarda: a resposta tem de ser igual ao que uma leitura devolveria. */
    private Instant agora() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private void auditar(String acao, UUID usuario, Consent consentimento, String ip, Map<String, Object> detalhes) {
        trilha.registrar(new EventoDeAuditoria(usuario, acao, TIPO_DA_ENTIDADE, consentimento.id(), ip, detalhes));
    }

    private static Map<String, Object> detalhesDe(Consent consentimento) {
        return new TreeMap<>(Map.of("purpose", consentimento.purpose().name(), "policyVersion",
                consentimento.policyVersion()));
    }

    private static ConsentState situacao(Consent consentimento) {
        return new ConsentState(consentimento.purpose(),
                consentimento.revokedAt() == null ? ConsentStatus.GRANTED : ConsentStatus.REVOKED,
                consentimento.policyVersion(), consentimento.grantedAt(), consentimento.revokedAt());
    }
}
