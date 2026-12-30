package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;
import org.yaml.snakeyaml.Yaml;

/** M-0061, os jobs do outbox: a cada segundo o relay, de hora em hora o expurgo, os dois com lock. */
class PublicacaoDoOutboxTest {

    @Test
    void deve_publicar_num_job_e_expurgar_no_outro() {
        // prova: cada job faz o seu trabalho · mata: corpo vazio; os dois trocados
        List<String> chamadas = new ArrayList<>();
        OutboxStore loja = new OutboxStore() {
            @Override
            public List<OutboxMessage> lockPending(OutboxMessage after, int limit) {
                chamadas.add("travar");
                return List.of();
            }

            @Override
            public void markPublished(UUID id, Instant at) {
                chamadas.add("marcar");
            }

            @Override
            public int deletePublishedBefore(Instant cutoff) {
                chamadas.add("apagar");
                return 0;
            }
        };
        PublicacaoDoOutbox job = new PublicacaoDoOutbox(new OutboxRelay(loja, mensagem -> { },
                TransactionOperations.withoutTransaction(), Clock.systemUTC()));

        job.publicar();
        assertThat(chamadas).containsExactly("travar");

        chamadas.clear();
        job.expurgar();
        assertThat(chamadas).containsExactly("apagar");
    }

    @ParameterizedTest
    @CsvSource({"publicar, ${fintrack.outbox.cron}, relay-do-outbox",
        "expurgar, ${fintrack.outbox.expurgo-cron}, expurgo-do-outbox"})
    void deve_rodar_na_agenda_da_configuracao_com_lock(String metodo, String cron, String nome)
            throws NoSuchMethodException {
        // prova: agenda pela configuração e ShedLock (R11) · mata: sem @Scheduled; cron fixo; sem lock; lock com o
        // mesmo nome nos dois, que faria um esperar o outro
        Method job = PublicacaoDoOutbox.class.getDeclaredMethod(metodo);

        assertThat(job.getAnnotation(Scheduled.class)).isNotNull()
                .extracting(Scheduled::cron, Scheduled::zone).containsExactly(cron, "UTC");
        assertThat(job.getAnnotation(SchedulerLock.class)).isNotNull()
                .extracting(SchedulerLock::name).isEqualTo(nome);
    }

    @Test
    void deve_publicar_a_cada_segundo_e_expurgar_de_hora_em_hora_e_nada_nos_testes() {
        // prova: a cadência da fase e a suíte sem relay sozinho · mata: a cada minuto; expurgo a cada segundo;
        // ligado no perfil test
        assertThat(cron("application.yml", "cron")).isEqualTo("* * * * * *");
        assertThat(cron("application.yml", "expurgo-cron")).matches("0 [1-5]?[0-9] \\* \\* \\* \\*");
        assertThat(cron("application-test.yml", "cron")).isEqualTo("-");
        assertThat(cron("application-test.yml", "expurgo-cron")).isEqualTo("-");
    }

    @SuppressWarnings("unchecked")
    private static String cron(String arquivo, String chave) {
        Map<String, Object> raiz = new Yaml().load(Repo.ler(Repo.doRepositorio("backend/src/main/resources/"
                + arquivo)));
        Map<String, Object> fintrack = (Map<String, Object>) raiz.get("fintrack");
        Map<String, Object> outbox = (Map<String, Object>) fintrack.getOrDefault("outbox", Map.of());
        return String.valueOf(outbox.get(chave));
    }
}
