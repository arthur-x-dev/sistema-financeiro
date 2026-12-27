package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.auth.application.port.in.PurgeExpiredTokens;
import com.fintrack.auth.application.port.in.PurgeExpiredTokens.Expurgo;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** M-0009, o job: roda o expurgo uma vez e deixa dito quanto saiu de cada tabela. O agendamento e o lock são do IT. */
class LimpezaDeTokensTest {

    private final Logger log = (Logger) LoggerFactory.getLogger(LimpezaDeTokens.class);
    private final ListAppender<ILoggingEvent> linhas = new ListAppender<>();
    private Level nivelDeAntes;

    @BeforeEach
    void ouvirOLog() {
        nivelDeAntes = log.getLevel();
        log.setLevel(Level.INFO);
        linhas.start();
        log.addAppender(linhas);
    }

    @AfterEach
    void soltarOLog() {
        log.detachAppender(linhas);
        log.setLevel(nivelDeAntes);
    }

    @Test
    void deve_expurgar_uma_vez_e_registrar_cada_contagem_no_seu_lugar_quando_o_job_roda() {
        // prova: quem opera sabe o que saiu de cada tabela · mata: não chamar o expurgo; contagens trocadas entre si
        AtomicInteger chamadas = new AtomicInteger();
        PurgeExpiredTokens expurgo = () -> {
            chamadas.incrementAndGet();
            return new Expurgo(3, 50, 700);
        };

        new LimpezaDeTokens(expurgo).limpar();

        assertThat(chamadas).hasValue(1);
        assertThat(linhas.list).singleElement().satisfies(linha -> {
            assertThat(linha.getLevel()).isEqualTo(Level.INFO);
            assertThat(linha.getFormattedMessage()).contains("3 access tokens revogados", "50 refresh tokens",
                    "700 tokens de redefinicao");
        });
    }

    @Test
    void deve_deixar_a_falha_subir_sem_registrar_contagem_quando_o_expurgo_quebra() {
        // prova: expurgo que falhou não se anuncia como feito; quem registra o erro é o agendador · mata: engolir a falha
        IllegalStateException falha = new IllegalStateException("test expurgo quebrou");

        assertThatThrownBy(() -> new LimpezaDeTokens(() -> {
            throw falha;
        }).limpar()).isSameAs(falha);
        assertThat(linhas.list).isEmpty();
    }
}
