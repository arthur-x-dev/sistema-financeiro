package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * O bloqueio partilhado entre as instâncias. A regra de {@link RegraDoBloqueio} roda num script, para conferir e contar
 * serem um passo só. O tempo é o do {@link Clock}; o TTL do Redis só recolhe o que já não vale.
 */
final class BloqueioNoRedis implements BloqueioDeLogin {

    /** Guarda {@code n} (falhas) e {@code t} (última tentativa permitida, em ms); responde a espera em ms e se arma. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RESERVAR = new DefaultRedisScript<>("""
            local agora, memoria, limiar = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
            local primeiro, maximo = tonumber(ARGV[4]), tonumber(ARGV[5])
            local guardado = redis.call('HMGET', KEYS[1], 'n', 't')
            local n, t = tonumber(guardado[1]) or 0, tonumber(guardado[2]) or 0
            if agora - t >= memoria then n = 0 end
            if n >= limiar then
              local falta = t + math.min(primeiro * 2 ^ (n - limiar), maximo) - agora
              if falta > 0 then return {falta, 0} end
            end
            n = n + 1
            redis.call('HSET', KEYS[1], 'n', n, 't', ARGV[1])
            redis.call('PEXPIRE', KEYS[1], memoria)
            return {0, n >= limiar and 1 or 0}
            """, List.class);

    private final StringRedisTemplate redis;
    private final ChavesDoLimite chaves;
    private final Clock clock;

    BloqueioNoRedis(StringRedisTemplate redis, ChavesDoLimite chaves, Clock clock) {
        this.redis = redis;
        this.chaves = chaves;
        this.clock = clock;
    }

    @Override
    public Reserva reservar(String email) {
        List<?> resposta = redis.execute(RESERVAR, List.of(chaves.doEmail(email)),
                String.valueOf(clock.millis()), ms(RegraDoBloqueio.MEMORIA),
                String.valueOf(RegraDoBloqueio.FALHAS_ATE_BLOQUEAR), ms(RegraDoBloqueio.PRIMEIRO_BLOQUEIO),
                ms(RegraDoBloqueio.BLOQUEIO_MAXIMO));
        return new Reserva(Duration.ofMillis((Long) resposta.get(0)), (Long) resposta.get(1) == 1);
    }

    @Override
    public void liberar(String email) {
        redis.delete(chaves.doEmail(email));
    }

    private static String ms(Duration duracao) {
        return String.valueOf(duracao.toMillis());
    }
}
