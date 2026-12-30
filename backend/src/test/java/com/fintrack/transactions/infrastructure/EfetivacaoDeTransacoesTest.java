package com.fintrack.transactions.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import com.fintrack.transactions.application.port.in.PostDueTransactions;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.yaml.snakeyaml.Yaml;

/** M-0055, o job da efetivação: chama o caso de uso uma vez, de hora em hora e com lock. */
class EfetivacaoDeTransacoesTest {

    @Test
    void deve_efetivar_uma_vez_por_disparo() {
        // prova: o job faz o trabalho · mata: corpo vazio
        AtomicInteger chamadas = new AtomicInteger();
        PostDueTransactions efetivacao = chamadas::incrementAndGet;

        new EfetivacaoDeTransacoes(efetivacao).efetivar();

        assertThat(chamadas).hasValue(1);
    }

    @Test
    void deve_rodar_na_agenda_da_configuracao_com_lock() throws NoSuchMethodException {
        // prova: job com ShedLock (R11) · mata: sem @Scheduled; cron fixo; sem lock ou com o nome de outro job
        Method efetivar = EfetivacaoDeTransacoes.class.getDeclaredMethod("efetivar");

        Scheduled agenda = efetivar.getAnnotation(Scheduled.class);
        assertThat(agenda).isNotNull();
        assertThat(agenda.cron()).isEqualTo("${fintrack.efetivacao.cron}");
        assertThat(agenda.zone()).isEqualTo("UTC");
        SchedulerLock lock = efetivar.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo("efetivacao-de-transacoes");
    }

    @Test
    void deve_estar_de_hora_em_hora_na_aplicacao_e_desligado_nos_testes() {
        // prova: o «de hora em hora» e a regra 10 da fase · mata: diário; a cada minuto; ligado no perfil test
        assertThat(cron("application.yml")).matches("0 [1-5]?[0-9] \\* \\* \\* \\*");
        assertThat(cron("application-test.yml")).isEqualTo("-");
    }

    @SuppressWarnings("unchecked")
    private static String cron(String arquivo) {
        Map<String, Object> raiz = new Yaml().load(Repo.ler(Repo.doRepositorio("backend/src/main/resources/"
                + arquivo)));
        Map<String, Object> fintrack = (Map<String, Object>) raiz.get("fintrack");
        Map<String, Object> efetivacao = (Map<String, Object>) fintrack.getOrDefault("efetivacao", Map.of());
        return String.valueOf(efetivacao.get("cron"));
    }
}
