package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.ResetPasswordCommand;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.TokenDeRedefinicaoInvalidoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.ChangePassword;
import com.fintrack.users.application.port.in.UserContact;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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

/** M-0011, a redefinição com tudo dublado: a ordem (token, senha, sessões, trilha, bloqueio) numa transação só. */
@Tag("seguranca")
class ResetPasswordServiceTest {

    private static final String TOKEN = "test-token-de-redefinicao";
    private static final String SENHA = "test-senha-nova-de-teste-123";
    private static final String EMAIL = "test-ana@exemplo.com";
    private static final String IP = "203.0.113.7";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    private final List<String> passos = new ArrayList<>();
    private final List<byte[]> consumidos = new ArrayList<>();
    private final List<Instant> instantes = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private boolean emTransacao;
    private Optional<UUID> dono = Optional.of(ID);
    private Optional<UserContact> trocou = Optional.of(new UserContact(ID, EMAIL));

    private final TestClock relogio = new TestClock();
    private final RefreshTokenStore sessoes = Mockito.mock(RefreshTokenStore.class, chamada -> {
        assertThat(chamada.getMethod().getName()).isEqualTo("encerrarSessoes");
        passos.add("encerrar " + chamada.getArgument(0) + marca());
        instantes.add(chamada.getArgument(1));
        return 2;
    });

    private String marca() {
        return emTransacao ? " na transacao" : "";
    }

    private final PasswordResetTokenStore tokens = new PasswordResetTokenStore() {
        @Override
        public void substituir(NovoTokenDeReset token) {
            throw new AssertionError("a redefinição não emite token");
        }

        @Override
        public int invalidar(UUID usuario, Instant quando) {
            throw new AssertionError("a redefinição não invalida por usuário");
        }

        @Override
        public int apagarVencidos(Instant ate, int maximo) {
            throw new AssertionError("a redefinição não expurga");
        }

        @Override
        public Optional<UUID> consumir(byte[] hash, Instant agora) {
            passos.add("consumir" + marca());
            consumidos.add(hash);
            instantes.add(agora);
            return dono;
        }
    };

    private final ChangePassword senhas = (id, senha) -> {
        assertThat(senha).isEqualTo(SENHA);
        passos.add("trocar " + id + marca());
        return trocou;
    };

    private final BloqueioDeLogin bloqueio = new BloqueioDeLogin() {
        @Override
        public Reserva reservar(String email) {
            throw new AssertionError("a redefinição não tenta login");
        }

        @Override
        public void liberar(String email) {
            passos.add("liberar " + email + marca());
        }
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        passos.add("auditar " + evento.acao() + marca());
        auditados.add(evento);
    };

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                emTransacao = false;
            }
        }
    };

    private void redefinir() {
        new ResetPasswordService(tokens, senhas, sessoes, bloqueio, trilha, relogio, transacao)
                .reset(new ResetPasswordCommand(TOKEN, SENHA, IP));
    }

    @Test
    void deve_consumir_trocar_encerrar_e_auditar_numa_transacao_e_so_entao_liberar_o_bloqueio() throws Exception {
        // prova: a senha muda ANTES de encerrar as sessões (senão um login no meio sobrevive) e o bloqueio da M-0010
        // cai depois do commit · mata: encerrar antes de trocar; passos fora da transação; não liberar
        Instant antes = relogio.instant();

        redefinir();

        assertThat(passos).containsExactly("consumir na transacao", "trocar " + ID + " na transacao",
                "encerrar " + ID + " na transacao", "auditar PASSWORD_RESET na transacao", "liberar " + EMAIL);
        assertThat(consumidos.get(0))
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(TOKEN.getBytes(StandardCharsets.UTF_8)));
        assertThat(instantes).allSatisfy(i -> assertThat(i).isAfter(antes).isBefore(relogio.instant()));
        EventoDeAuditoria evento = auditados.get(0);
        assertThat(evento.ator()).isEqualTo(ID);
        assertThat(evento.tipoDaEntidade()).isEqualTo("user");
        assertThat(evento.idDaEntidade()).isEqualTo(ID);
        assertThat(evento.ip()).isEqualTo(IP);
        assertThat(String.valueOf(evento.detalhes())).doesNotContain(TOKEN).doesNotContain(SENHA).doesNotContain(EMAIL);
    }

    @Test
    void deve_recusar_sem_hash_sem_sessao_e_sem_trilha_quando_o_token_nao_vale() {
        // prova: token inválido não custa Argon2 nem derruba ninguém · mata: trocar antes de consumir; auditar lixo
        dono = Optional.empty();

        assertThatThrownBy(this::redefinir).isInstanceOf(TokenDeRedefinicaoInvalidoException.class);
        assertThat(passos).containsExactly("consumir na transacao");
    }

    @Test
    void deve_recusar_sem_encerrar_sessoes_nem_liberar_quando_o_usuario_nao_esta_ativo() {
        // prova: conta bloqueada ou em exclusão não muda pelo link · mata: ignorar o vazio de changePassword
        trocou = Optional.empty();

        assertThatThrownBy(this::redefinir).isInstanceOf(TokenDeRedefinicaoInvalidoException.class);
        assertThat(passos).containsExactly("consumir na transacao", "trocar " + ID + " na transacao");
    }

    @Test
    void deve_omitir_token_e_senha_no_toString_do_comando() {
        // prova: nada sensível vai a log · mata: toString padrão do record
        assertThat(new ResetPasswordCommand(TOKEN, SENHA, IP).toString()).startsWith("ResetPasswordCommand")
                .doesNotContain(TOKEN).doesNotContain(SENHA);
    }
}
