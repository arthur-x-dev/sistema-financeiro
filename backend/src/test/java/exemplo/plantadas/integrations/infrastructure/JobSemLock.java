package exemplo.plantadas.integrations.infrastructure;

import org.springframework.scheduling.annotation.Scheduled;

/** R11: @Scheduled sem @SchedulerLock. */
public class JobSemLock {
    @Scheduled(fixedRate = 1000)
    void executa() {
    }
}
