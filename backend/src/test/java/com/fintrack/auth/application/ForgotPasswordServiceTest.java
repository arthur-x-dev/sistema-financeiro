package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.out.AvisoDeRedefinicao;
import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.FindActiveUserByEmail;
import com.fintrack.users.application.port.in.UserContact;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * M-0011, o pedido de redefinição com tudo dublado. O que a anti-enumeração promete aqui: no caminho da resposta só há os
 * limites; o usuário é procurado e o e-mail sai numa tarefa à parte, então o tempo do 202 não depende de a conta existir.
 * A tarefa fica guardada até o teste a rodar.
 */
@Tag("seguranca")
class ForgotPasswordServiceTest {

    private static final String DIGITADO = "TEST-ANA@exemplo.com";
    private static final String GUARDADO = "test-ana@exemplo.com";
    private static final String IP = "203.0.113.7";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    private final List<String> passos = new ArrayList<>();
    private final List<Runnable> tarefas = new ArrayList<>();
    private final List<NovoTokenDeReset> gravados = new ArrayList<>();
    private final List<String[]> avisos = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private boolean emTransacao;
    private Optional<Duration> esperaDoIp = Optional.empty();
    private Optional<Duration> esperaDoEmail = Optional.empty();
    private Optional<UserContact> contato = Optional.of(new UserContact(ID, GUARDADO));
    private RuntimeException falhaDoEnvio;
    private Executor executor = tarefas::add;

    private final TestClock relogio = new TestClock();

    private final LimiteDeTaxa limite = (cota, chave) -> {
        passos.add("limite " + cota + " " + chave);
        return cota == Cota.ESQUECI_POR_IP ? esperaDoIp : esperaDoEmail;
    };

    private final FindActiveUserByEmail usuarios = email -> {
        passos.add("procurar " + email);
        return contato;
    };

    private final PasswordResetTokenStore tokens = new PasswordResetTokenStore() {
        @Override
        public int invalidar(UUID usuario, Instant quando) {
            throw new AssertionError("o pedido não invalida por usuário");
        }

        @Override
        public int apagarVencidos(Instant ate, int maximo) {
            throw new AssertionError("o pedido de redefinição não expurga");
        }

        @Override
        public void substituir(NovoTokenDeReset token) {
            passos.add("gravar" + (emTransacao ? " na transacao" : ""));
            gravados.add(token);
        }

        @Override
        public Optional<UUID> consumir(byte[] hash, Instant agora) {
            throw new AssertionError("o pedido não consome token");
        }
    };

    private final AvisoDeRedefinicao aviso = (email, token) -> {
        passos.add("enviar" + (emTransacao ? " na transacao" : ""));
        if (falhaDoEnvio != null) {
            throw falhaDoEnvio;
        }
        avisos.add(new String[] {email, token});
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        passos.add("auditar " + evento.acao() + (emTransacao ? " na transacao" : ""));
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

    private void pedir() {
        new ForgotPasswordService(limite, tarefa -> executor.execute(tarefa), usuarios, tokens, aviso, trilha, relogio,
                transacao).request(new ForgotPasswordCommand(DIGITADO, IP));
    }

    private void rodarTarefas() {
        List.copyOf(tarefas).forEach(Runnable::run);
    }

    private static final String LIMITE_DO_IP = "limite " + Cota.ESQUECI_POR_IP + " " + IP;
    private static final String LIMITE_DO_EMAIL = "limite " + Cota.ESQUECI_POR_EMAIL + " " + DIGITADO;

    @Test
    void deve_so_conferir_os_limites_no_caminho_da_resposta_quando_o_pedido_chega() {
        // prova: nada que dependa da conta roda antes da resposta · mata: procurar, gravar ou enviar de forma síncrona
        pedir();

        assertThat(passos).containsExactly(LIMITE_DO_IP, LIMITE_DO_EMAIL);
        assertThat(tarefas).hasSize(1);
    }

    @Test
    void deve_gravar_auditar_e_so_depois_do_commit_enviar_ao_endereco_guardado_quando_a_conta_existe() throws Exception {
        // prova: token de 256 bits, só o SHA-256 no banco, 30 minutos, e-mail ao endereço do cadastro · mata: guardar o
        // token; enviar ao texto digitado (roubo por caixa Unicode); enviar segurando a transação; validade errada
        Instant antes = relogio.instant();

        pedir();
        rodarTarefas();

        assertThat(passos).containsExactly(LIMITE_DO_IP, LIMITE_DO_EMAIL, "procurar " + DIGITADO,
                "gravar na transacao", "auditar PASSWORD_RESET_REQUESTED na transacao", "enviar");
        assertThat(avisos).hasSize(1);
        assertThat(avisos.get(0)[0]).isEqualTo(GUARDADO);
        String token = avisos.get(0)[1];
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
        NovoTokenDeReset gravado = gravados.get(0);
        assertThat(gravado.usuario()).isEqualTo(ID);
        assertThat(gravado.hash())
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        assertThat(gravado.criadoEm()).isAfter(antes).isBefore(relogio.instant());
        assertThat(Duration.between(gravado.criadoEm(), gravado.expiraEm())).isEqualTo(Duration.ofMinutes(30));
        EventoDeAuditoria evento = auditados.get(0);
        assertThat(evento.tipoDaEntidade()).isEqualTo("user");
        assertThat(evento.idDaEntidade()).isEqualTo(ID);
        assertThat(evento.ator()).isNull();
        assertThat(evento.ip()).isEqualTo(IP);
        assertThat(String.valueOf(evento.detalhes())).doesNotContain(token).doesNotContain(GUARDADO);
    }

    @Test
    void deve_gerar_um_token_diferente_a_cada_pedido() {
        // prova: aleatório · mata: token derivado do usuário ou do instante
        pedir();
        pedir();
        rodarTarefas();

        assertThat(avisos.get(0)[1]).isNotEqualTo(avisos.get(1)[1]);
        assertThat(gravados.get(0).id()).isNotEqualTo(gravados.get(1).id());
    }

    @Test
    void deve_nao_gravar_enviar_nem_auditar_quando_nao_ha_conta_ativa() {
        // prova: inexistente ou não ativo não deixa rastro que se possa inundar · mata: enviar "conta não existe";
        // gravar token sem dono; auditar o e-mail pedido
        contato = Optional.empty();

        pedir();
        rodarTarefas();

        assertThat(gravados).isEmpty();
        assertThat(avisos).isEmpty();
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_registrar_a_falha_sem_lancar_quando_o_smtp_esta_fora() {
        // prova: SMTP fora fica na trilha e não sobe · mata: exceção que mata a thread sem rastro; e-mail ou token nos
        // detalhes (a mensagem do JavaMail traz o endereço)
        falhaDoEnvio = new IllegalStateException("falha ao enviar para " + GUARDADO);

        pedir();
        rodarTarefas();

        assertThat(auditados).extracting(EventoDeAuditoria::acao)
                .containsExactly("PASSWORD_RESET_REQUESTED", "PASSWORD_RESET_EMAIL_FAILED");
        EventoDeAuditoria falha = auditados.get(1);
        assertThat(falha.idDaEntidade()).isEqualTo(ID);
        assertThat(String.valueOf(falha.detalhes())).doesNotContain(GUARDADO);
    }

    @Test
    void deve_aceitar_o_pedido_quando_a_fila_de_envio_esta_cheia() {
        // prova: fila cheia não vira 500 nem segura a resposta · mata: propagar a recusa; rodar na thread do pedido
        executor = tarefa -> {
            throw new RejectedExecutionException("cheia");
        };

        pedir();

        assertThat(passos).containsExactly(LIMITE_DO_IP, LIMITE_DO_EMAIL);
    }

    @Test
    void deve_recusar_pelo_ip_sem_tocar_no_limite_do_email_quando_o_ip_estourou() {
        // prova: quem estourou o IP não gasta a cota de um e-mail alheio · mata: e-mail antes do IP
        esperaDoIp = Optional.of(Duration.ofSeconds(9));

        assertThatThrownBy(this::pedir).isInstanceOfSatisfying(LimiteExcedidoException.class,
                e -> assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(9)));
        assertThat(passos).containsExactly(LIMITE_DO_IP);
        assertThat(tarefas).isEmpty();
    }

    @Test
    void deve_recusar_pelo_email_antes_de_saber_se_a_conta_existe() {
        // prova: o 429 não revela a conta · mata: limite por e-mail só para conta existente
        esperaDoEmail = Optional.of(Duration.ofSeconds(11));
        contato = Optional.empty();

        assertThatThrownBy(this::pedir).isInstanceOfSatisfying(LimiteExcedidoException.class,
                e -> assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(11)));
        assertThat(passos).containsExactly(LIMITE_DO_IP, LIMITE_DO_EMAIL);
        assertThat(tarefas).isEmpty();
    }

    @Test
    void deve_omitir_email_token_e_hash_no_toString() {
        // prova: nada sensível vai a log · mata: toString padrão dos records
        assertThat(new ForgotPasswordCommand(GUARDADO, IP).toString()).startsWith("ForgotPasswordCommand")
                .doesNotContain(GUARDADO);
        NovoTokenDeReset novo = new NovoTokenDeReset(ID, ID, new byte[] {11, 22, 33}, Instant.EPOCH, Instant.EPOCH);
        assertThat(novo.toString()).startsWith("NovoTokenDeReset").doesNotContain("11, 22").doesNotContain("[B@");
    }
}
