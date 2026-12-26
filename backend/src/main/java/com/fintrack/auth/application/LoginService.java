package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import com.github.f4b6a3.uuid.UuidCreator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionOperations;

/**
 * O login (ADR-0001 seção 4, decisão D7): access token de 15 minutos e refresh opaco de 14 dias, do qual só o SHA-256 é
 * guardado. No sucesso, o refresh e a linha da trilha vão na mesma transação; a recusa é auditada sem transação em volta e
 * sem exceção, para que nada desfaça a linha, e sem dizer de quem era.
 *
 * <p>Antes da senha vêm o limite do IP e o bloqueio do e-mail (D6). A tentativa é contada como falha antes do hash, para
 * uma rajada não conferir mais senhas que o limite; bloqueado, nem a senha certa entra. Quem passa do limite recebe 429 sem
 * linha na trilha, que assim não pode ser inundada; o bloqueio armado deixa uma.
 */
public final class LoginService implements Login {

    static final String ACAO_SUCESSO = "LOGIN_SUCCEEDED";
    static final String ACAO_RECUSA = "LOGIN_FAILED";
    static final String ACAO_BLOQUEIO = "LOGIN_BLOCKED";
    static final String TIPO_DA_ENTIDADE = "user";
    static final Duration VALIDADE_DO_ACCESS = Duration.ofMinutes(15);
    static final Duration VALIDADE_DO_REFRESH = Duration.ofDays(14);
    private static final int BYTES_DO_REFRESH = 32;

    private final VerifyCredentials credenciais;
    private final RefreshTokenStore tokens;
    private final AccessTokenIssuer emissor;
    private final TrilhaDeAuditoria trilha;
    private final Clock clock;
    private final TransactionOperations transacao;
    private final LimiteDeTaxa limite;
    private final BloqueioDeLogin bloqueio;
    private final SecureRandom aleatorio = new SecureRandom();

    public LoginService(VerifyCredentials credenciais, RefreshTokenStore tokens, AccessTokenIssuer emissor,
            TrilhaDeAuditoria trilha, Clock clock, TransactionOperations transacao, LimiteDeTaxa limite,
            BloqueioDeLogin bloqueio) {
        this.credenciais = Objects.requireNonNull(credenciais);
        this.tokens = Objects.requireNonNull(tokens);
        this.emissor = Objects.requireNonNull(emissor);
        this.trilha = Objects.requireNonNull(trilha);
        this.clock = Objects.requireNonNull(clock);
        this.transacao = Objects.requireNonNull(transacao);
        this.limite = Objects.requireNonNull(limite);
        this.bloqueio = Objects.requireNonNull(bloqueio);
    }

    @Override
    public Optional<LoginResult> login(LoginCommand comando) {
        limite.consumir(Cota.LOGIN_POR_IP, comando.ip()).ifPresent(espera -> {
            throw new LimiteExcedidoException(espera);
        });
        Reserva reserva = bloqueio.reservar(comando.email());
        if (!reserva.permitida()) {
            throw new LimiteExcedidoException(reserva.espera());
        }
        Optional<VerifiedUser> usuario = credenciais.verify(comando.email(), comando.password());
        if (usuario.isEmpty()) {
            auditarRecusa(ACAO_RECUSA, comando.ip());
            if (reserva.bloqueiaSeFalhar()) {
                auditarRecusa(ACAO_BLOQUEIO, comando.ip());
            }
            return Optional.empty();
        }
        bloqueio.liberar(comando.email());
        return Optional.of(abrirSessao(usuario.get(), comando.ip()));
    }

    private void auditarRecusa(String acao, String ip) {
        trilha.registrar(new EventoDeAuditoria(null, acao, TIPO_DA_ENTIDADE, null, ip, null));
    }

    private LoginResult abrirSessao(VerifiedUser usuario, String ip) {
        Instant agora = clock.instant();
        String refresh = novoRefresh();
        NovoRefreshToken registro = new NovoRefreshToken(UuidCreator.getTimeOrderedEpoch(agora), usuario.id(),
                UUID.randomUUID(), sha256(refresh), agora, agora.plus(VALIDADE_DO_REFRESH));
        String access = emissor.issue(usuario.id(), usuario.roles(), UUID.randomUUID(), agora,
                agora.plus(VALIDADE_DO_ACCESS));
        transacao.executeWithoutResult(status -> {
            tokens.inserir(registro);
            trilha.registrar(new EventoDeAuditoria(usuario.id(), ACAO_SUCESSO, TIPO_DA_ENTIDADE, usuario.id(), ip,
                    null));
        });
        return new LoginResult(access, VALIDADE_DO_ACCESS, refresh, VALIDADE_DO_REFRESH);
    }

    private String novoRefresh() {
        byte[] bytes = new byte[BYTES_DO_REFRESH];
        aleatorio.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] sha256(String texto) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
