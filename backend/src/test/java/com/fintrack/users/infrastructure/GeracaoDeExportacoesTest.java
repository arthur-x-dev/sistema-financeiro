package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.in.ProcessDataExports;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/** M-0014, o job da exportação: chama o caso de uso uma vez, na agenda da configuração e com lock. */
class GeracaoDeExportacoesTest {

    @Test
    void deve_processar_uma_vez_por_disparo() {
        // prova: o job faz o trabalho · mata: corpo vazio
        AtomicInteger chamadas = new AtomicInteger();
        ProcessDataExports processo = chamadas::incrementAndGet;

        new GeracaoDeExportacoes(processo).gerar();

        assertThat(chamadas).hasValue(1);
    }

    @Test
    void deve_rodar_na_agenda_da_configuracao_com_lock() throws NoSuchMethodException {
        // prova: D9, gerada por job com ShedLock · mata: sem @Scheduled; cron fixo no código; sem lock ou com o nome de
        // outro job (a limpeza e a exportação se excluiriam)
        Method gerar = GeracaoDeExportacoes.class.getDeclaredMethod("gerar");

        Scheduled agenda = gerar.getAnnotation(Scheduled.class);
        assertThat(agenda).isNotNull();
        assertThat(agenda.cron()).isEqualTo("${fintrack.exportacao.cron}");
        assertThat(agenda.zone()).isEqualTo("UTC");
        SchedulerLock lock = gerar.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo("exportacao-de-dados");
    }
}
