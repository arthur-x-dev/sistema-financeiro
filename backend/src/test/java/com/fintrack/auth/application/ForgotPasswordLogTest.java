package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.UserContact;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0037 (reforço da M-0011): o que a tarefa em segundo plano escreve quando o envio ou o banco falha. */
@Tag("seguranca")
class ForgotPasswordLogTest {

    private static final String EMAIL = "test-marcador-do-log@exemplo.com";

    private final List<Runnable> tarefas = new ArrayList<>();
    private RuntimeException falhaDoEnvio;
    private RuntimeException falhaDoBanco;

    private final PasswordResetTokenStore tokens = new PasswordResetTokenStore() {
        @Override
        public void substituir(NovoTokenDeReset token) {
            if (falhaDoBanco != null) {
                throw falhaDoBanco;
            }
        }

        @Override
        public Optional<UUID> consumir(byte[] hash, Instant agora) {
            throw new AssertionError("o pedido não consome token");
        }

        @Override
        public int invalidar(UUID usuario, Instant quando) {
            throw new AssertionError("o pedido não invalida por usuário");
        }

        @Override
        public int apagarVencidos(Instant ate, int maximo) {
            throw new AssertionError("o pedido não expurga");
        }
    };

    private final ForgotPasswordService servico = new ForgotPasswordService(
            (cota, chave) -> Optional.empty(),
            tarefas::add,
            email -> Optional.of(new UserContact(UUID.randomUUID(), EMAIL)),
            tokens,
            (email, token) -> {
                if (falhaDoEnvio != null) {
                    throw falhaDoEnvio;
                }
            },
            evento -> {
            },
            new TestClock(),
            new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> acao) {
                    return acao.doInTransaction(new SimpleTransactionStatus());
                }
            });

    private final Logger log = (Logger) LoggerFactory.getLogger(ForgotPasswordService.class);
    private final ListAppender<ILoggingEvent> registros = new ListAppender<>();

    @BeforeEach
    void ouvirOLog() {
        registros.start();
        log.addAppender(registros);
    }

    @AfterEach
    void soltarOLog() {
        log.detachAppender(registros);
    }

    private void pedirERodar() {
        servico.request(new ForgotPasswordCommand(EMAIL, "203.0.113.7"));
        List.copyOf(tarefas).forEach(Runnable::run);
    }

    @Test
    void deve_deixar_a_excecao_do_envio_fora_do_log_quando_o_smtp_falha_citando_o_endereco() {
        // prova: a mensagem do JavaMail traz o endereço e não vai ao log · mata: exceção como argumento do log; a
        // mensagem dela concatenada; falha engolida sem linha nenhuma
        falhaDoEnvio = new IllegalStateException("falha ao enviar para " + EMAIL);

        pedirERodar();

        exigirSoAClasse();
    }

    @Test
    void deve_engolir_a_falha_do_banco_sem_escrever_a_mensagem_quando_a_gravacao_quebra() {
        // prova: ninguém espera a tarefa: a falha não sobe e o log leva só a classe · mata: atender sem captura (a
        // exceção vai para a thread, com a mensagem); exceção ou mensagem no log
        falhaDoBanco = new IllegalStateException("duplicate key (email)=(" + EMAIL + ")");

        assertThatCode(this::pedirERodar).doesNotThrowAnyException();

        exigirSoAClasse();
    }

    private void exigirSoAClasse() {
        assertThat(registros.list).singleElement().satisfies(r -> {
            assertThat(r.getFormattedMessage()).contains(IllegalStateException.class.getName())
                    .doesNotContain("test-marcador-do-log");
            assertThat(r.getThrowableProxy()).isNull();
        });
    }
}
