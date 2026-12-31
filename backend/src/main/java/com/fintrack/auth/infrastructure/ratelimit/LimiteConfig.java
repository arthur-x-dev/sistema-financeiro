package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.LimiteDoCadastroService;
import com.fintrack.auth.application.port.in.LimiteDeRecusasDoWebhook;
import com.fintrack.auth.application.port.in.LimiteDoCadastro;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.RastrosDeTentativas;
import com.fintrack.shared.audit.IpHmac;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Fiação do limite de tentativas: Redis na frente, memória da instância atrás. */
@Configuration(proxyBeanMethods = false)
class LimiteConfig {

    /** Teto de cada estrutura em memória. */
    private static final int MAX_CHAVES = 10_000;

    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComRedis {

        @Bean
        QuedaParaMemoria quedaParaMemoria(MeterRegistry medidas) {
            return new QuedaParaMemoria(medidas);
        }

        @Bean
        LimiteDeTaxa limiteDeTaxa(@Value("${fintrack.rate-limit.login-por-minuto-por-ip}") int login,
                @Value("${fintrack.rate-limit.cadastro-por-hora-por-ip}") int cadastro,
                @Value("${fintrack.rate-limit.esqueci-por-hora-por-ip}") int esqueci,
                RedisConnectionFactory conexoes, IpHmac hmac, Clock clock, QuedaParaMemoria queda) {
            LimiteDeTaxa noRedis = new LimiteDeTaxaNoRedis(conexoes, new ChavesDoLimite(hmac),
                    new TetosDasCotas(login, cadastro, esqueci), clock);
            LimiteDeTaxa emMemoria = new LimiteDeTaxaEmMemoria(clock, login, cadastro, esqueci, MAX_CHAVES);
            return (cota, chave) -> queda.tentar(() -> noRedis.consumir(cota, chave),
                    () -> emMemoria.consumir(cota, chave));
        }

        @Bean
        LimiteDeRecusasDoWebhook limiteDeRecusasDoWebhook(RedisConnectionFactory conexoes, IpHmac hmac, Clock clock,
                QuedaParaMemoria queda) {
            return new RecusasComReserva(new RecusasNoRedis(conexoes, new ChavesDoLimite(hmac), clock),
                    new RecusasEmMemoria(clock, MAX_CHAVES), queda);
        }

        @Bean
        BloqueioDeLogin bloqueioDeLogin(StringRedisTemplate redis, IpHmac hmac, Clock clock, QuedaParaMemoria queda) {
            return new BloqueioComReserva(new BloqueioNoRedis(redis, new ChavesDoLimite(hmac), clock),
                    new BloqueioEmMemoria(clock, MAX_CHAVES), queda);
        }

        @Bean
        RastrosDeTentativas rastrosDeTentativas(StringRedisTemplate redis, IpHmac hmac) {
            return new RastrosNoRedis(redis, new ChavesDoLimite(hmac));
        }

        @Bean
        LimiteDoCadastro limiteDoCadastro(LimiteDeTaxa limite) {
            return new LimiteDoCadastroService(limite);
        }
    }

    /** O contrato do OpenAPI não precisa do limite funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemRedis {

        @Bean
        LimiteDoCadastro limiteDoCadastro() {
            return ip -> {
                throw new UnsupportedOperationException("sem Redis no perfil openapi");
            };
        }

        @Bean
        LimiteDeRecusasDoWebhook limiteDeRecusasDoWebhook() {
            return new LimiteDeRecusasDoWebhook() {
                @Override
                public void exigir(String ip) {
                    throw new UnsupportedOperationException("sem Redis no perfil openapi");
                }

                @Override
                public void contar(String ip) {
                    throw new UnsupportedOperationException("sem Redis no perfil openapi");
                }
            };
        }
    }
}
