package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.ChangeOwnPasswordCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0012, a troca de senha com tudo dublado: o limite, a ordem das escritas, a transação, a trilha e a sessão nova. */
@Tag("seguranca")
class ChangeOwnPasswordServiceTest {

    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String ATUAL = "test-senha-atual-de-teste-1";
    private static final String NOVA = "test-senha-nova-de-teste-123";
    private static final String IP = "203.0.113.7";
    private static final String CHAVE = "troca-de-senha:" + ID;
    private static final VerifiedUser ANA = new VerifiedUser(ID, List.of("USER", "ADMIN"), "test-carimbo");

    private final List<String> passos = new ArrayList<>();
    private final List<Instant> instantes = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<NovoRefreshToken> gravados = new ArrayList<>();
    private boolean emTransacao;
    private boolean desfeita;
    private boolean confirmada;
    private Optional<VerifiedUser> conferida = Optional.of(ANA);
    private boolean trocou = true;
    private Reserva reserva = new Reserva(Duration.ZERO, false);
    private final TestClock relogio = new TestClock();

    private String marca() {
        return emTransacao ? " na transacao" : "";
    }

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                T r = acao.doInTransaction(new SimpleTransactionStatus());
                confirmada = true;
                return r;
            } catch (RuntimeException e) {
                desfeita = true;
                throw e;
            } finally {
                emTransacao = false;
            }
        }
    };

    private final OwnPassword senhas = new OwnPassword() {
        @Override
        public Optional<VerifiedUser> check(UUID id, String password) {
            assertThat(id).isEqualTo(ID);
            assertThat(password).isEqualTo(ATUAL);
            passos.add("conferir" + marca());
            return conferida;
        }

        @Override
        public boolean replace(VerifiedUser checked, String newPassword) {
            assertThat(checked).isEqualTo(ANA);
            assertThat(newPassword).isEqualTo(NOVA);
            passos.add("trocar" + marca());
            return trocou;
        }
    };

    private final PasswordResetTokenStore links = Mockito.mock(PasswordResetTokenStore.class, chamada -> {
        assertThat(chamada.getMethod().getName()).isEqualTo("invalidar");
        assertThat((UUID) chamada.getArgument(0)).isEqualTo(ID);
        passos.add("invalidar links" + marca());
        instantes.add(chamada.getArgument(1));
        return 1;
    });

    private final RefreshTokenStore sessoes = Mockito.mock(RefreshTokenStore.class, chamada -> {
        String metodo = chamada.getMethod().getName();
        if (metodo.equals("encerrarSessoes")) {
            assertThat((UUID) chamada.getArgument(0)).isEqualTo(ID);
            passos.add("encerrar sessoes" + marca());
            instantes.add(chamada.getArgument(1));
            return 3;
        }
        assertThat(metodo).isEqualTo("inserir");
        passos.add("inserir sessao" + marca());
        gravados.add(chamada.getArgument(0));
        return null;
    });

    private final BloqueioDeLogin bloqueio = new BloqueioDeLogin() {
        @Override
        public Reserva reservar(String chave) {
            passos.add("reservar " + chave);
            return reserva;
        }

        @Override
        public void liberar(String chave) {
            passos.add("liberar " + chave + marca() + (confirmada ? " depois do commit" : " sem commit"));
        }
    };

    private final AccessTokenIssuer emissor = (sub, roles, jti, emitido, expira) -> {
        assertThat(sub).isEqualTo(ID);
        assertThat(roles).containsExactly("USER", "ADMIN");
        assertThat(Duration.between(emitido, expira)).isEqualTo(Duration.ofMinutes(15));
        return "test-access-token-novo";
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        auditados.add(evento);
        passos.add("auditar " + evento.acao() + marca());
    };

    private final ChangeOwnPasswordService servico = new ChangeOwnPasswordService(senhas, links, sessoes, emissor,
            bloqueio, trilha, relogio, transacao);

    private static ChangeOwnPasswordCommand comando() {
        return new ChangeOwnPasswordCommand(ID, ATUAL, NOVA, IP);
    }

    @Test
    void deve_trocar_encerrar_e_abrir_a_sessao_nova_nesta_ordem_numa_transacao_so_quando_a_senha_confere() {
        // prova: atômico, e links antes da linha do usuário (mesma ordem de travas da redefinição) · mata: inserir antes
        // de encerrar; trocar antes de invalidar (deadlock); Argon2 da conferência dentro da transação; liberar antes
        servico.change(comando());

        assertThat(passos).containsExactly("reservar " + CHAVE, "conferir", "invalidar links na transacao",
                "trocar na transacao", "encerrar sessoes na transacao", "inserir sessao na transacao",
                "auditar PASSWORD_CHANGED na transacao", "liberar " + CHAVE + " depois do commit");
    }

    @Test
    void deve_devolver_uma_sessao_de_familia_nova_guardando_so_o_sha256_do_refresh_quando_troca() throws Exception {
        // prova: quem trocou continua dentro · mata: não emitir; reusar família; guardar o token; TTL
        LoginResult r = servico.change(comando());

        assertThat(r.accessToken()).isEqualTo("test-access-token-novo");
        assertThat(r.accessTokenTtl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(r.refreshTokenTtl()).isEqualTo(Duration.ofDays(14));
        NovoRefreshToken gravado = gravados.get(0);
        assertThat(gravado.usuario()).isEqualTo(ID);
        assertThat(gravado.hash()).isEqualTo(MessageDigest.getInstance("SHA-256")
                .digest(r.refreshToken().getBytes(StandardCharsets.UTF_8)));
        assertThat(Duration.between(gravado.criadoEm(), gravado.expiraEm())).isEqualTo(Duration.ofDays(14));
    }

    @Test
    void deve_auditar_a_troca_sem_senha_nem_detalhe_quando_troca() {
        // prova: trilha · mata: ator ou entidade errados; senha no details
        servico.change(comando());

        EventoDeAuditoria e = auditados.get(0);
        assertThat(e.acao()).isEqualTo("PASSWORD_CHANGED");
        assertThat(e.ator()).isEqualTo(ID);
        assertThat(e.idDaEntidade()).isEqualTo(ID);
        assertThat(e.tipoDaEntidade()).isEqualTo("user");
        assertThat(e.ip()).isEqualTo(IP);
        assertThat(e.detalhes()).isNull();
    }

    @Test
    void deve_recusar_sem_conferir_a_senha_nem_tocar_em_nada_quando_as_tentativas_estao_bloqueadas() {
        // prova: limite antes do Argon2, sem trilha inundável · mata: conferir antes de reservar; 400 no bloqueio
        reserva = new Reserva(Duration.ofSeconds(60), false);

        assertThatThrownBy(() -> servico.change(comando())).isInstanceOfSatisfying(LimiteExcedidoException.class,
                e -> assertThat(e.retryAfterEmSegundos()).isEqualTo(60));
        assertThat(passos).containsExactly("reservar " + CHAVE);
    }

    @Test
    void deve_auditar_a_falha_fora_da_transacao_e_manter_a_tentativa_contada_quando_a_senha_atual_esta_errada() {
        // prova: nada muda e o erro conta · mata: liberar no erro; abrir transação; encerrar sessões
        conferida = Optional.empty();

        assertThatThrownBy(() -> servico.change(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(passos).containsExactly("reservar " + CHAVE, "conferir", "auditar PASSWORD_CHANGE_FAILED");
        assertThat(auditados.get(0).ator()).isEqualTo(ID);
        assertThat(auditados.get(0).ip()).isEqualTo(IP);
    }

    @Test
    void deve_auditar_o_bloqueio_quando_a_falha_arma_a_espera() {
        // prova: o bloqueio armado deixa linha · mata: ignorar bloqueiaSeFalhar
        conferida = Optional.empty();
        reserva = new Reserva(Duration.ZERO, true);

        assertThatThrownBy(() -> servico.change(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(passos).containsExactly("reservar " + CHAVE, "conferir", "auditar PASSWORD_CHANGE_FAILED",
                "auditar PASSWORD_CHANGE_BLOCKED");
    }

    @Test
    void deve_desfazer_tudo_quando_a_senha_mudou_entre_a_conferencia_e_a_troca() {
        // prova: quem perde a corrida não encerra nem abre sessão · mata: ignorar o false do replace; exceção fora da
        // transação (os links ficariam invalidados)
        trocou = false;

        assertThatThrownBy(() -> servico.change(comando())).isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(desfeita).isTrue();
        assertThat(passos).containsExactly("reservar " + CHAVE, "conferir", "invalidar links na transacao",
                "trocar na transacao");
    }

    @Test
    void deve_omitir_as_senhas_e_o_ip_no_toString_do_comando() {
        // prova: senha não vai a log · mata: toString padrão do record
        assertThat(comando().toString()).doesNotContain(ATUAL).doesNotContain(NOVA).doesNotContain(IP);
    }
}
