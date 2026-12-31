package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/**
 * O limite partilhado entre as instâncias (Bucket4j). Usa a conexão que o Spring já mantém, pedida a cada
 * operação: a aplicação sobe sem Redis e volta a ele sozinha. O prazo é o do comando do Lettuce
 * ({@code spring.data.redis.timeout}), não o {@code requestTimeout} do Bucket4j, que mede pelo {@link Clock}.
 */
final class LimiteDeTaxaNoRedis implements LimiteDeTaxa {

    private static final Duration FOLGA_DO_TTL = Duration.ofMinutes(1);

    private final RedisConnectionFactory conexoes;
    private final ChavesDoLimite chaves;
    private final TetosDasCotas tetos;
    private final RelogioDoBalde relogio;

    LimiteDeTaxaNoRedis(RedisConnectionFactory conexoes, ChavesDoLimite chaves, TetosDasCotas tetos, Clock clock) {
        this.conexoes = conexoes;
        this.chaves = chaves;
        this.tetos = tetos;
        this.relogio = new RelogioDoBalde(clock);
    }

    @Override
    public Optional<Duration> consumir(Cota cota, String chave) {
        byte[] noRedis = chaves.daCota(cota, tetos.de(cota), chave).getBytes(StandardCharsets.UTF_8);
        BucketConfiguration balde = BucketConfiguration.builder().addLimit(tetos.banda(cota)).build();
        try (RedisConnection conexao = conexoes.getConnection()) {
            return EsperaDoBalde.de(baldes(conexao, relogio).builder().build(noRedis, () -> balde)
                    .tryConsumeAndReturnRemaining(1));
        }
    }

    @SuppressWarnings("unchecked")
    static ProxyManager<byte[]> baldes(RedisConnection conexao, RelogioDoBalde relogio) {
        return Bucket4jLettuce.casBasedBuilder((RedisAsyncCommands<byte[], byte[]>) conexao.getNativeConnection())
                .clientClock(relogio)
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(FOLGA_DO_TTL))
                .build();
    }
}
