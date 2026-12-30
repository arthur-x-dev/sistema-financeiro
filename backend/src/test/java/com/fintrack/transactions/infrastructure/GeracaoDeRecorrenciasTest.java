package com.fintrack.transactions.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.yaml.snakeyaml.Yaml;

/** M-0056, o job das recorrências: chama o caso de uso uma vez, de hora em hora e com lock próprio. */
class GeracaoDeRecorrenciasTest {

    @Test
    void deve_gerar_uma_vez_por_disparo() {
        // prova: o job faz o trabalho · mata: corpo vazio
        AtomicInteger chamadas = new AtomicInteger();
        GenerateDueTransactions geracao = chamadas::incrementAndGet;

        new GeracaoDeRecorrencias(geracao).gerar();

        assertThat(chamadas).hasValue(1);
    }

    @Test
    void deve_rodar_na_agenda_da_configuracao_com_lock_proprio() throws NoSuchMethodException {
        // prova: job com ShedLock · mata: sem @Scheduled; cron fixo; sem lock ou com o nome do job da efetivação
        Method gerar = GeracaoDeRecorrencias.class.getDeclaredMethod("gerar");

        Scheduled agenda = gerar.getAnnotation(Scheduled.class);
        assertThat(agenda).isNotNull();
        assertThat(agenda.cron()).isEqualTo("${fintrack.recorrencias.cron}");
        assertThat(agenda.zone()).isEqualTo("UTC");
        SchedulerLock lock = gerar.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo("geracao-de-recorrencias");
    }

    @Test
    void deve_estar_de_hora_em_hora_noutro_minuto_e_desligado_nos_testes() {
        // prova: agendador de uma thread só · mata: diário; no mesmo minuto da efetivação; ligado no perfil test
        assertThat(cron("application.yml", "recorrencias")).matches("0 [1-5]?[0-9] \\* \\* \\* \\*")
                .isNotEqualTo(cron("application.yml", "efetivacao"));
        assertThat(cron("application-test.yml", "recorrencias")).isEqualTo("-");
    }

    @SuppressWarnings("unchecked")
    private static String cron(String arquivo, String job) {
        Map<String, Object> raiz = new Yaml().load(Repo.ler(Repo.doRepositorio("backend/src/main/resources/"
                + arquivo)));
        Map<String, Object> fintrack = (Map<String, Object>) raiz.get("fintrack");
        Map<String, Object> bloco = (Map<String, Object>) fintrack.getOrDefault(job, Map.of());
        return String.valueOf(bloco.get("cron"));
    }
}
