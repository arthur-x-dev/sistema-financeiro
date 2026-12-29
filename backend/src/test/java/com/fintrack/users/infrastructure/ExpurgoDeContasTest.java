package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.in.PurgeDeletedAccounts;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/** M-0015, o job do expurgo: chama o caso de uso uma vez, na agenda da configuração e com lock. */
class ExpurgoDeContasTest {

    @Test
    void deve_expurgar_uma_vez_por_disparo() {
        // prova: o job faz o trabalho · mata: corpo vazio
        AtomicInteger chamadas = new AtomicInteger();
        PurgeDeletedAccounts expurgo = chamadas::incrementAndGet;

        new ExpurgoDeContas(expurgo).expurgar();

        assertThat(chamadas).hasValue(1);
    }

    @Test
    void deve_rodar_na_agenda_da_configuracao_com_lock() throws NoSuchMethodException {
        // prova: job com ShedLock (R11) · mata: sem @Scheduled; cron fixo; sem lock ou com o nome de outro job
        Method expurgar = ExpurgoDeContas.class.getDeclaredMethod("expurgar");

        Scheduled agenda = expurgar.getAnnotation(Scheduled.class);
        assertThat(agenda).isNotNull();
        assertThat(agenda.cron()).isEqualTo("${fintrack.expurgo-de-contas.cron}");
        assertThat(agenda.zone()).isEqualTo("UTC");
        SchedulerLock lock = expurgar.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo("expurgo-de-contas");
    }
}
