package com.fintrack.testsupport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Relógio de teste (ADR-0002 seção 7): começa em {@link #INICIO} e avança {@link #PASSO} a cada leitura,
 * de modo que {@code createdAt} e {@code updatedAt} nunca coincidem por acaso. {@link #avancar(Duration)}
 * dá o salto (carência da LGPD, expiração de token, virada de mês).
 */
public final class TestClock extends Clock {

    public static final Instant INICIO = Instant.parse("2026-01-15T12:00:00Z");
    public static final Duration PASSO = Duration.ofMillis(1);

    private final AtomicReference<Instant> agora;
    private final ZoneId zona;

    public TestClock() {
        this(new AtomicReference<>(INICIO), ZoneOffset.UTC);
    }

    private TestClock(AtomicReference<Instant> agora, ZoneId zona) {
        this.agora = agora;
        this.zona = zona;
    }

    @Override
    public Instant instant() {
        return agora.getAndUpdate(t -> t.plus(PASSO));
    }

    /** Salto explícito; negativo não é permitido (o tempo de teste só anda para a frente). */
    public void avancar(Duration salto) {
        if (salto.isNegative()) {
            throw new IllegalArgumentException("o TestClock só avança: " + salto);
        }
        agora.updateAndGet(t -> t.plus(salto));
    }

    @Override
    public ZoneId getZone() {
        return zona;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new TestClock(agora, zone);
    }
}
