package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.TestClock;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

/** M-0010: o contrato do limite por IP contra o bean da aplicação sobre o Redis, com os números de produção. */
@IntegrationTest
@TestPropertySource(properties = {
    "fintrack.rate-limit.login-por-minuto-por-ip=30",
    "fintrack.rate-limit.cadastro-por-hora-por-ip=10"})
class LimiteDeTaxaNoRedisIT extends LimiteDeTaxaContrato {

    @Autowired
    LimiteDeTaxa doContexto;

    @Autowired
    TestClock doRelogio;

    @Autowired
    StringRedisTemplate redis;

    @Override
    LimiteDeTaxa limite() {
        return doContexto;
    }

    @Override
    TestClock relogio() {
        return doRelogio;
    }

    @Test
    void deve_guardar_o_balde_no_redis_com_ttl_e_sem_o_ip() {
        // prova: vale entre instâncias e não põe IP no Redis (LGPD) · mata: balde local; chave sem TTL; IP em claro
        String ip = "198.51.100.231";
        Set<String> antes = new HashSet<>(redis.keys("*"));

        doContexto.consumir(Cota.CADASTRO_POR_IP, ip);

        Set<String> novas = new HashSet<>(redis.keys("*"));
        novas.removeAll(antes);
        assertThat(novas).isNotEmpty();
        for (String chave : novas) {
            assertThat(chave).doesNotContain(ip);
            assertThat(redis.getExpire(chave)).isBetween(1L, Duration.ofHours(2).toSeconds());
        }
    }
}
