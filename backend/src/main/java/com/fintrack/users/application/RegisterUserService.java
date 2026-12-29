package com.fintrack.users.application;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.AcessoProibidoException;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.RegisterUser;
import com.fintrack.users.application.port.in.RegisterUserCommand;
import com.fintrack.users.application.port.in.RegisteredUser;
import com.fintrack.users.application.port.out.NovoUsuario;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import com.fintrack.users.domain.event.UserRegistered;
import com.github.f4b6a3.uuid.UuidCreator;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Cadastra o usuário, os consentimentos e a linha da trilha na MESMA transação; o evento {@link UserRegistered} só sai
 * depois do commit. A unicidade do e-mail é do índice do banco (a violação vira 409 no armazenamento), nunca de um
 * {@code SELECT} antes. No modo {@code FIRST_USER_ONLY} a trava do banco serializa a conferência «existe algum usuário?»
 * e a gravação, para que dois cadastros com o banco vazio não gerem dois administradores.
 */
public final class RegisterUserService implements RegisterUser {

    static final String ACAO = "USER_REGISTERED";
    static final String TIPO_DA_ENTIDADE = "user";
    static final String LOCALE_PADRAO = "pt-BR";
    static final String FUSO_PADRAO = "America/Sao_Paulo";

    private final UserStore usuarios;
    private final PasswordHasher hasher;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final ApplicationEventPublisher eventos;
    private final SignupMode modo;
    private final String versaoDaPolitica;

    public RegisterUserService(UserStore usuarios, PasswordHasher hasher, TrilhaDeAuditoria trilha, Clock clock,
            TransactionOperations transacao, ApplicationEventPublisher eventos, SignupMode modo,
            String versaoDaPolitica) {
        this.usuarios = Objects.requireNonNull(usuarios);
        this.hasher = Objects.requireNonNull(hasher);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.eventos = Objects.requireNonNull(eventos);
        this.modo = Objects.requireNonNull(modo);
        this.versaoDaPolitica = Objects.requireNonNull(versaoDaPolitica);
    }

    @Override
    public RegisteredUser register(RegisterUserCommand comando) {
        Instant agora = clock.instant();
        RegisteredUser cadastrado = transacao.execute(status -> gravar(comando, agora));
        // fora da transação: quem ouve já enxerga o usuário commitado
        eventos.publishEvent(new UserRegistered(cadastrado.id(), agora));
        return cadastrado;
    }

    private RegisteredUser gravar(RegisterUserCommand comando, Instant agora) {
        List<String> papeis = List.of("USER");
        if (modo == SignupMode.FIRST_USER_ONLY) {
            usuarios.travarCadastro();
            if (usuarios.existeAlgumUsuario()) {
                throw new AcessoProibidoException();
            }
            papeis = List.of("USER", "ADMIN");
        }
        UUID id = UuidCreator.getTimeOrderedEpoch(agora);
        usuarios.inserir(new NovoUsuario(id, comando.email(), hasher.hash(comando.password()), comando.displayName(),
                papeis, agora));
        for (ConsentPurpose finalidade : comando.consents()) {
            usuarios.inserirConsentimento(id, finalidade, versaoDaPolitica, agora);
        }
        trilha.registrar(new EventoDeAuditoria(id, ACAO, TIPO_DA_ENTIDADE, id, comando.ip(),
                Map.of("roles", papeis)));
        // quem baixa a caixa do e-mail é o banco: a resposta leva o que ficou gravado
        String email = usuarios.buscarPerfil(id).orElseThrow().email();
        return new RegisteredUser(id, email, comando.displayName(), papeis);
    }
}
