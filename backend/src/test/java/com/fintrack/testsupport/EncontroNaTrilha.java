package com.fintrack.testsupport;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Alarga a janela da corrida do primeiro {@code ADMIN} (B9, D1) sem mexer na produção: embrulha a
 * {@link TrilhaDeAuditoria}, que o cadastro chama DENTRO da transação, depois de gravar o usuário e antes do commit, e faz
 * quem chega ali esperar (no máximo {@code espera}) que {@code participantes} transações estejam ali ao mesmo tempo.
 * Com a corrida resolvida no banco (trava, índice, isolamento), a segunda transação nunca chega junto da primeira: a
 * primeira espera o tempo todo e segue, e a outra só entra depois do commit dela. Sem a proteção, as duas se encontram e
 * as duas gravam um {@code ADMIN}. Sem isto, a janela de milissegundos entre a conferência e o commit deixava o mutante
 * «sem trava» sobreviver cinco rodadas de 20 threads (medido na ficha). Não usa {@code Thread.sleep} (R10): é um latch com
 * prazo. Desarmado, não faz nada.
 */
@TestConfiguration(proxyBeanMethods = false)
public class EncontroNaTrilha {

    private static final AtomicReference<CountDownLatch> LATCH = new AtomicReference<>();
    private static volatile long esperaEmMs;

    /** Arma o encontro para a próxima rodada: quem chega à trilha espera até {@code espera} por {@code participantes}. */
    public static void armar(int participantes, Duration espera) {
        esperaEmMs = espera.toMillis();
        LATCH.set(new CountDownLatch(participantes));
    }

    public static void desarmar() {
        LATCH.set(null);
    }

    @Bean
    static BeanPostProcessor embrulharATrilha() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String nome) {
                if (bean instanceof TrilhaDeAuditoria trilha && !(bean instanceof ComEncontro)) {
                    return new ComEncontro(trilha);
                }
                return bean;
            }
        };
    }

    private record ComEncontro(TrilhaDeAuditoria destino) implements TrilhaDeAuditoria {
        @Override
        public void registrar(EventoDeAuditoria evento) {
            destino.registrar(evento);
            CountDownLatch latch = LATCH.get();
            if (latch != null) {
                latch.countDown();
                try {
                    latch.await(esperaEmMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
