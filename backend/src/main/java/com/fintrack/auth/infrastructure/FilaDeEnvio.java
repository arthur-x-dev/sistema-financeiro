package com.fintrack.auth.infrastructure;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * As threads que atendem os pedidos de redefinição, com fila limitada: cheia, recusa. Não é um {@code Executor} de
 * propósito, porque um bean desse tipo tomaria o lugar do executor padrão do Spring Boot.
 */
final class FilaDeEnvio implements DisposableBean {

    private static final int THREADS = 2;
    private static final int FILA = 100;

    private final ThreadPoolTaskExecutor threads = new ThreadPoolTaskExecutor();

    FilaDeEnvio() {
        threads.setCorePoolSize(THREADS);
        threads.setMaxPoolSize(THREADS);
        threads.setQueueCapacity(FILA);
        threads.setThreadNamePrefix("redefinicao-");
        threads.setTaskDecorator(FilaDeEnvio::comOMdcDeQuemPediu);
        threads.initialize();
    }

    /** @throws java.util.concurrent.RejectedExecutionException se a fila está cheia */
    void enfileirar(Runnable tarefa) {
        threads.execute(tarefa);
    }

    /** O correlationId do pedido segue no log e na trilha do que roda depois dele. */
    private static Runnable comOMdcDeQuemPediu(Runnable tarefa) {
        Map<String, String> contexto = MDC.getCopyOfContextMap();
        return () -> {
            if (contexto != null) {
                MDC.setContextMap(contexto);
            }
            try {
                tarefa.run();
            } finally {
                MDC.clear();
            }
        };
    }

    @Override
    public void destroy() {
        threads.shutdown();
    }
}
