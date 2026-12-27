package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.LoginCommand;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.RefreshGravado;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0007, o caso de uso do login com todo o resto dublado: o que se grava, o que se assina e o que se audita. */
@Tag("seguranca")
class LoginServiceTest {

    private static final String EMAIL = "test-ana@exemplo.com";
    private static final String SENHA = "test-senha-de-login-12345";
    private static final String IP = "203.0.113.7";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    private record Emissao(UUID sub, List<String> roles, UUID jti, Instant emitido, Instant expira) {
    }

    private boolean emTransacao;
    private int transacoesAbertas;
    private final List<NovoRefreshToken> gravados = new ArrayList<>();
    private final List<Boolean> gravadoNaTransacao = new ArrayList<>();
    private final List<Emissao> emissoes = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Boolean> auditadoNaTransacao = new ArrayList<>();

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            transacoesAbertas++;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                emTransacao = false;
            }
        }
    };

    private final RefreshTokenStore tokens = new RefreshTokenStore() {
        @Override
        public void inserir(NovoRefreshToken novo) {
            gravados.add(novo);
            gravadoNaTransacao.add(emTransacao);
        }

        @Override
        public Optional<RefreshGravado> travarFamilia(byte[] hash) {
            throw new AssertionError("o login não lê token");
        }

        @Override
        public void rotacionar(UUID usado, NovoRefreshToken sucessor) {
            throw new AssertionError("o login não rotaciona");
        }

        @Override
        public int revogarFamilia(UUID familia, Instant quando) {
            throw new AssertionError("o login não revoga");
        }

        @Override
        public int encerrarFamilia(UUID familia, Instant quando) {
            throw new AssertionError("o login não encerra por logout");
        }

        @Override
        public int apagarFamiliasVencidas(Instant ate, int maximoDeFamilias) {
            throw new AssertionError("o login não expurga");
        }

        @Override
        public int encerrarSessoes(UUID usuario, Instant quando) {
            throw new AssertionError("o login não encerra sessões");
        }
    };

    private final AccessTokenIssuer emissor = (sub, roles, jti, emitido, expira) -> {
        emissoes.add(new Emissao(sub, roles, jti, emitido, expira));
        return "test-access-token-" + emissoes.size();
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        auditados.add(evento);
        auditadoNaTransacao.add(emTransacao);
    };

    private final TestClock relogio = new TestClock();

    /** A ordem das idas ao limite, ao bloqueio e à conferência da senha. */
    private final List<String> passos = new ArrayList<>();
    private Optional<Duration> esperaDoIp = Optional.empty();
    private Reserva reserva = new Reserva(Duration.ZERO, false);

    private final LimiteDeTaxa limite = (cota, ip) -> {
        passos.add("limite " + cota + " " + ip);
        return esperaDoIp;
    };

    private final BloqueioDeLogin bloqueio = new BloqueioDeLogin() {
        @Override
        public Reserva reservar(String email) {
            passos.add("reservar " + email);
            return reserva;
        }

        @Override
        public void liberar(String email) {
            passos.add("liberar " + email);
        }
    };

    private boolean credencialInalterada = true;
    private final List<Boolean> confirmadoNaTransacao = new ArrayList<>();
    private final List<Integer> gravadosAoConfirmar = new ArrayList<>();

    private LoginService servico(Optional<VerifiedUser> resposta) {
        VerifyCredentials credenciais = new VerifyCredentials() {
            @Override
            public Optional<VerifiedUser> verify(String email, String senha) {
                assertThat(email).isEqualTo(EMAIL);
                assertThat(senha).isEqualTo(SENHA);
                passos.add("verificar");
                return resposta;
            }

            @Override
            public boolean stillValid(VerifiedUser usuario) {
                confirmadoNaTransacao.add(emTransacao);
                gravadosAoConfirmar.add(gravados.size());
                return credencialInalterada;
            }
        };
        return new LoginService(credenciais, tokens, emissor, trilha, relogio, transacao, limite, bloqueio);
    }

    private static LoginCommand comando() {
        return new LoginCommand(EMAIL, SENHA, IP);
    }

    private static Optional<VerifiedUser> aceito() {
        return Optional.of(new VerifiedUser(ID, List.of("USER", "ADMIN"), "test-carimbo"));
    }

    private static byte[] sha256(String texto) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void deve_emitir_access_de_15_minutos_com_sub_papeis_e_jti_quando_as_credenciais_conferem() {
        // prova: D7 e as claims · mata: TTL trocado; exp calculado de outro instante; relógio do sistema; jti fixo
        Instant antes = relogio.instant();
        LoginService s = servico(aceito());

        LoginResult a = s.login(comando()).orElseThrow();
        LoginResult b = s.login(comando()).orElseThrow();

        Instant depois = relogio.instant();
        assertThat(a.accessToken()).isEqualTo("test-access-token-1");
        assertThat(a.accessTokenTtl()).isEqualTo(Duration.ofMinutes(15));
        Emissao e = emissoes.get(0);
        assertThat(e.sub()).isEqualTo(ID);
        assertThat(e.roles()).containsExactly("USER", "ADMIN");
        assertThat(e.emitido()).isAfter(antes).isBefore(depois);
        assertThat(Duration.between(e.emitido(), e.expira())).isEqualTo(Duration.ofMinutes(15));
        assertThat(emissoes.get(1).jti()).isNotEqualTo(e.jti());
        assertThat(b.refreshToken()).isNotEqualTo(a.refreshToken());
    }

    @Test
    void deve_guardar_so_o_sha256_do_refresh_opaco_com_familia_criacao_e_14_dias_quando_o_login_vale()
            throws Exception {
        // prova: o banco nunca vê o token; o que a M-0008 precisa · mata: gravar o token; família ou id repetidos; TTL
        Instant antes = relogio.instant();
        LoginService s = servico(aceito());

        LoginResult a = s.login(comando()).orElseThrow();
        s.login(comando()).orElseThrow();

        Instant depois = relogio.instant();
        assertThat(a.refreshTokenTtl()).isEqualTo(Duration.ofDays(14));
        assertThat(Base64.getUrlDecoder().decode(a.refreshToken())).as("256 bits aleatórios, base64url").hasSize(32);
        assertThat(a.refreshToken()).doesNotContain("=").doesNotContain(".");
        NovoRefreshToken gravado = gravados.get(0);
        assertThat(gravado.hash()).isEqualTo(sha256(a.refreshToken()));
        assertThat(gravado.usuario()).isEqualTo(ID);
        assertThat(gravado.criadoEm()).isAfter(antes).isBefore(depois);
        assertThat(Duration.between(gravado.criadoEm(), gravado.expiraEm())).isEqualTo(Duration.ofDays(14));
        assertThat(gravado.id()).isNotEqualTo(gravados.get(1).id());
        assertThat(gravado.familia()).as("cada login abre uma família").isNotEqualTo(gravados.get(1).familia());
    }

    @Test
    void deve_gravar_o_refresh_e_auditar_na_mesma_transacao_quando_o_login_vale() {
        // prova: não há sessão sem trilha · mata: auditar ou gravar fora da transação; auditar com dado pessoal
        servico(aceito()).login(comando()).orElseThrow();

        assertThat(gravadoNaTransacao).containsExactly(true);
        assertThat(auditadoNaTransacao).containsExactly(true);
        EventoDeAuditoria evento = auditados.get(0);
        assertThat(evento.acao()).isEqualTo("LOGIN_SUCCEEDED");
        assertThat(evento.tipoDaEntidade()).isEqualTo("user");
        assertThat(evento.ator()).isEqualTo(ID);
        assertThat(evento.idDaEntidade()).isEqualTo(ID);
        assertThat(evento.ip()).isEqualTo(IP);
        assertThat(String.valueOf(evento.detalhes())).doesNotContain(EMAIL).doesNotContain(SENHA);
    }

    @Test
    void deve_auditar_a_recusa_sem_emitir_nem_gravar_nada_quando_as_credenciais_nao_conferem() {
        // prova: recusa deixa trilha (P3 da M-0005) sem dizer de quem era · mata: não auditar; lançar em vez de devolver vazio
        Optional<LoginResult> r = servico(Optional.empty()).login(comando());

        assertThat(r).isEmpty();
        assertThat(emissoes).isEmpty();
        assertThat(gravados).isEmpty();
        assertThat(auditados).hasSize(1);
        EventoDeAuditoria evento = auditados.get(0);
        assertThat(evento.acao()).isEqualTo("LOGIN_FAILED");
        assertThat(evento.tipoDaEntidade()).isEqualTo("user");
        assertThat(evento.ator()).isNull();
        assertThat(evento.idDaEntidade()).isNull();
        assertThat(evento.ip()).isEqualTo(IP);
        assertThat(String.valueOf(evento.detalhes())).doesNotContain(EMAIL).doesNotContain(SENHA);
    }

    @Test
    void deve_auditar_a_recusa_sem_abrir_transacao_quando_as_credenciais_nao_conferem() {
        // prova: nada em volta da recusa pode desfazer a linha da trilha · mata: registrar a recusa dentro de
        // transacao.execute; o login inteiro dentro de uma transação
        servico(Optional.empty()).login(comando());

        assertThat(auditadoNaTransacao).containsExactly(false);
        assertThat(transacoesAbertas).isZero();
    }

    @Test
    void deve_omitir_senha_email_e_tokens_no_toString_dos_objetos_do_login() {
        // prova: nada sensível vai a log por engano, e a linha ainda diz o que é · mata: o toString padrão do record;
        // toString vazio
        LoginResult r = new LoginResult("test-access-abc", Duration.ofMinutes(15), "test-refresh-xyz",
                Duration.ofDays(14));

        assertThat(comando().toString()).startsWith("LoginCommand").doesNotContain(SENHA).doesNotContain(EMAIL);
        assertThat(r.toString()).startsWith("LoginResult").contains("PT15M").doesNotContain("test-access-abc")
                .doesNotContain("test-refresh-xyz");
    }

    // ---- M-0010: limite por IP e bloqueio por e-mail ---------------------------------------------------------

    private static final String LIMITE_DO_IP = "limite " + Cota.LOGIN_POR_IP + " " + IP;
    private static final String RESERVA = "reservar " + EMAIL;
    private static final String LIBERACAO = "liberar " + EMAIL;

    @Test
    void deve_reservar_a_tentativa_antes_de_conferir_a_senha_e_liberar_quando_o_login_vale() {
        // prova: IP, depois e-mail, depois o Argon2; o sucesso zera · mata: contar depois do hash; não zerar
        servico(aceito()).login(comando()).orElseThrow();

        assertThat(passos).containsExactly(LIMITE_DO_IP, RESERVA, "verificar", LIBERACAO);
    }

    @Test
    void deve_manter_a_tentativa_contada_quando_as_credenciais_nao_conferem() {
        // prova: a falha conta · mata: liberar na recusa
        servico(Optional.empty()).login(comando());

        assertThat(passos).containsExactly(LIMITE_DO_IP, RESERVA, "verificar");
    }

    @Test
    void deve_recusar_pelo_ip_sem_tocar_no_email_na_senha_nem_na_trilha_quando_o_ip_estourou() {
        // prova: quem estourou o IP não sobe o bloqueio de uma conta alheia nem gasta Argon2 · mata: reservar antes do
        // limite do IP; auditar cada recusa
        esperaDoIp = Optional.of(Duration.ofSeconds(7));
        LoginService s = servico(aceito());

        assertThatThrownBy(() -> s.login(comando())).isInstanceOfSatisfying(LimiteExcedidoException.class,
                e -> assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(7)));
        assertThat(passos).containsExactly(LIMITE_DO_IP);
        assertThat(auditados).isEmpty();
        assertThat(emissoes).isEmpty();
    }

    @Test
    void deve_recusar_sem_conferir_a_senha_quando_o_email_esta_bloqueado() {
        // prova: durante o bloqueio nem a senha certa entra · mata: conferir a senha primeiro; liberar na recusa
        reserva = new Reserva(Duration.ofSeconds(42), false);
        LoginService s = servico(aceito());

        assertThatThrownBy(() -> s.login(comando())).isInstanceOfSatisfying(LimiteExcedidoException.class,
                e -> assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(42)));
        assertThat(passos).containsExactly(LIMITE_DO_IP, RESERVA);
        assertThat(auditados).isEmpty();
        assertThat(gravados).isEmpty();
    }

    @Test
    void deve_auditar_o_bloqueio_armado_quando_a_tentativa_que_o_arma_falha() {
        // prova: uma linha por bloqueio, fora de transação, sem dizer de quem · mata: não auditar; auditar com o e-mail
        reserva = new Reserva(Duration.ZERO, true);

        servico(Optional.empty()).login(comando());

        assertThat(auditados).extracting(EventoDeAuditoria::acao).containsExactly("LOGIN_FAILED", "LOGIN_BLOCKED");
        EventoDeAuditoria bloqueado = auditados.get(1);
        assertThat(bloqueado.tipoDaEntidade()).isEqualTo("user");
        assertThat(bloqueado.ator()).isNull();
        assertThat(bloqueado.idDaEntidade()).isNull();
        assertThat(bloqueado.ip()).isEqualTo(IP);
        assertThat(String.valueOf(bloqueado.detalhes())).doesNotContain(EMAIL);
        assertThat(auditadoNaTransacao).containsOnly(false);
        assertThat(transacoesAbertas).isZero();
    }

    @Test
    void deve_nao_auditar_bloqueio_quando_a_tentativa_que_o_armaria_vale() {
        // prova: a 5ª com a senha certa não bloqueia · mata: auditar o bloqueio antes de conferir a senha
        reserva = new Reserva(Duration.ZERO, true);

        servico(aceito()).login(comando()).orElseThrow();

        assertThat(auditados).extracting(EventoDeAuditoria::acao).containsExactly("LOGIN_SUCCEEDED");
        assertThat(passos).endsWith(LIBERACAO);
    }

    // ---- M-0011: a senha pode mudar entre a conferência e a sessão --------------------------------------------

    @Test
    void deve_confirmar_a_credencial_dentro_da_transacao_e_antes_de_gravar_a_sessao() {
        // prova: a trava vale até o commit da sessão · mata: confirmar fora da transação ou depois de gravar
        servico(aceito()).login(comando()).orElseThrow();

        assertThat(confirmadoNaTransacao).containsExactly(true);
        assertThat(gravadosAoConfirmar).containsExactly(0);
    }

    @Test
    void deve_recusar_sem_gravar_sessao_nem_zerar_o_bloqueio_quando_a_senha_mudou_no_meio_do_login() {
        // prova: quem entrou com a senha antiga durante um reset não ganha sessão · mata: não olhar o stillValid;
        // liberar o bloqueio antes de saber; registrar LOGIN_SUCCEEDED
        credencialInalterada = false;

        Optional<LoginResult> r = servico(aceito()).login(comando());

        assertThat(r).isEmpty();
        assertThat(gravados).isEmpty();
        assertThat(passos).doesNotContain(LIBERACAO);
        assertThat(auditados).extracting(EventoDeAuditoria::acao).containsExactly("LOGIN_FAILED");
    }
}
