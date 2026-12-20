package exemplo.plantadas.integrations.infrastructure;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;

/** Amostra NEGATIVA de R11. */
public class JobComLock {
    @Scheduled(fixedRate = 1000)
    @SchedulerLock(name = "test-job")
    void executa() {
    }
}
