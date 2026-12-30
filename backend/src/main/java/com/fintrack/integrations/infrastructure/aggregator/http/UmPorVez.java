package com.fintrack.integrations.infrastructure.aggregator.http;

import com.fintrack.integrations.domain.port.BankConnectorException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Um pedido por vez do que muitas chamadas compartilham, como o token de cliente. A espera pela vez é de 10 s e
 * interrompível, e a falha de um pedido vale para quem já esperava: senão cada um faria a sua tentativa, em fila. Só
 * usar dentro de {@link ClienteHttp#executar}.
 */
public final class UmPorVez {

    private static final Duration PRAZO_PELA_VEZ = Duration.ofSeconds(10);

    private final ReentrantLock trava = new ReentrantLock();
    private final AtomicLong falhas = new AtomicLong();

    /** O que já está {@code guardado}; se nada serve, o que {@code pedir} trouxer. */
    public <T> T obter(Supplier<Optional<T>> guardado, Supplier<T> pedir) {
        long falhasNaChegada = falhas.get();
        esperar();
        try {
            // quem passou antes pode ter trazido o que faltava
            Optional<T> servido = guardado.get();
            if (servido.isPresent()) {
                return servido.get();
            }
            if (falhas.get() != falhasNaChegada) {
                throw new RecusaLocalException();
            }
            try {
                return pedir.get();
            } catch (BankConnectorException e) {
                falhas.incrementAndGet();
                throw e;
            }
        } finally {
            trava.unlock();
        }
    }

    private void esperar() {
        try {
            if (!trava.tryLock(PRAZO_PELA_VEZ.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new RecusaLocalException();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RecusaLocalException();
        }
    }
}
