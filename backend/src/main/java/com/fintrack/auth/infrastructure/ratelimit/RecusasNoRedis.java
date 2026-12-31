package com.fintrack.auth.infrastructure.ratelimit;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/** A cota de recusas partilhada entre as instâncias. */
final class RecusasNoRedis implements Recusas {

    private final RedisConnectionFactory conexoes;
    private final ChavesDoLimite chaves;
    private final RelogioDoBalde relogio;

    RecusasNoRedis(RedisConnectionFactory conexoes, ChavesDoLimite chaves, Clock clock) {
        this.conexoes = conexoes;
        this.chaves = chaves;
        this.relogio = new RelogioDoBalde(clock);
    }

    @Override
    public Optional<Duration> espera(String ip) {
        return noBalde(ip, balde -> Recusas.de(balde.estimateAbilityToConsume(1)));
    }

    @Override
    public void contar(String ip) {
        noBalde(ip, balde -> balde.tryConsume(1));
    }

    private <T> T noBalde(String ip, Function<Bucket, T> uso) {
        byte[] noRedis = chaves.dasRecusas(Recusas.POR_MINUTO, ip).getBytes(StandardCharsets.UTF_8);
        BucketConfiguration balde = BucketConfiguration.builder().addLimit(Recusas.banda()).build();
        try (RedisConnection conexao = conexoes.getConnection()) {
            return uso.apply(LimiteDeTaxaNoRedis.baldes(conexao, relogio).builder().build(noRedis, () -> balde));
        }
    }
}
