package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.RastrosDeTentativas;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Apaga do Redis o bloqueio do login e a cota do «esqueci» de um e-mail, com as chaves de {@link ChavesDoLimite}. Sem a
 * queda para a memória: com o Redis fora, a falha sobe.
 */
final class RastrosNoRedis implements RastrosDeTentativas {

    private final StringRedisTemplate redis;
    private final ChavesDoLimite chaves;

    RastrosNoRedis(StringRedisTemplate redis, ChavesDoLimite chaves) {
        this.redis = redis;
        this.chaves = chaves;
    }

    @Override
    public void esquecer(String email) {
        redis.delete(List.of(chaves.doEmail(email),
                chaves.daCota(Cota.ESQUECI_POR_EMAIL, TetosDasCotas.ESQUECI_POR_HORA_POR_EMAIL, email)));
    }
}
