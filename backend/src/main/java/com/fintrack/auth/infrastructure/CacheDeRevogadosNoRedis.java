package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.CacheDeRevogados;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * As revogações no Redis, partilhadas entre as instâncias; cada chave some quando o token venceria. Com o Redis fora,
 * responde «não está» e quem decide é o banco (ADR-0002 M3). O log sai só na mudança, para não ser inundado.
 */
final class CacheDeRevogadosNoRedis implements CacheDeRevogados {

    private static final Logger LOG = LoggerFactory.getLogger(CacheDeRevogadosNoRedis.class);
    private static final String PREFIXO = "fintrack:revogado:";

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final AtomicBoolean fora = new AtomicBoolean();

    CacheDeRevogadosNoRedis(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public void marcar(UUID jti, Instant expiraEm) {
        long ttl = Duration.between(clock.instant(), expiraEm).toMillis();
        if (ttl <= 0) {
            return;
        }
        try {
            redis.opsForValue().set(PREFIXO + jti, "1", Duration.ofMillis(ttl));
            respondeu();
        } catch (RuntimeException e) {
            falhou(e);
        }
    }

    @Override
    public boolean marcado(UUID jti) {
        try {
            boolean marcado = Boolean.TRUE.equals(redis.hasKey(PREFIXO + jti));
            respondeu();
            return marcado;
        } catch (RuntimeException e) {
            falhou(e);
            return false;
        }
    }

    private void respondeu() {
        if (fora.compareAndSet(true, false)) {
            LOG.info("revogacao de access token de volta ao Redis");
        }
    }

    private void falhou(RuntimeException e) {
        if (fora.compareAndSet(false, true)) {
            LOG.warn("revogacao de access token so pelo banco: o Redis falhou ({})", e.getClass().getName());
        }
    }
}
