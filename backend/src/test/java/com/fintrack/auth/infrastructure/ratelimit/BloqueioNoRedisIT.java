package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.shared.audit.IpHmac;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.TestClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * M-0010: o mesmo contrato contra o bean que a aplicação monta, com o Redis de verdade; mais o que só o Redis mostra (o
 * estado vive lá, com TTL e sem dado pessoal).
 */
@IntegrationTest
class BloqueioNoRedisIT extends BloqueioDeLoginContrato {

    @Autowired
    BloqueioDeLogin doContexto;

    @Autowired
    TestClock doRelogio;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    MeterRegistry medidas;

    @Autowired
    IpHmac hmac;

    @Override
    BloqueioDeLogin bloqueio() {
        return doContexto;
    }

    @Override
    TestClock relogio() {
        return doRelogio;
    }

    /** O adaptador do Redis direto: o bean leria o relógio da aplicação, e a queda para a memória esconderia o script. */
    @Override
    BloqueioDeLogin bloqueioCom(Clock outro) {
        return new BloqueioNoRedis(redis, new ChavesDoLimite(hmac), outro);
    }

    private Set<String> chaves() {
        return new HashSet<>(redis.keys("*"));
    }

    @Test
    void deve_guardar_no_redis_com_ttl_e_sem_o_email_quando_conta_uma_tentativa() throws Exception {
        // prova: o bloqueio vale entre instâncias, expira sozinho e não põe e-mail no Redis (LGPD) · mata: só memória;
        // chave sem TTL; e-mail em claro ou em SHA-256 sem chave (reversível por dicionário)
        String email = email();
        Set<String> antes = chaves();

        doContexto.reservar(email);

        Set<String> novas = chaves();
        novas.removeAll(antes);
        assertThat(novas).isNotEmpty();
        byte[] sha = MessageDigest.getInstance("SHA-256").digest(email.getBytes(StandardCharsets.UTF_8));
        for (String chave : novas) {
            assertThat(chave).doesNotContain(email).doesNotContain(email.substring(0, email.indexOf('@')))
                    .doesNotContain("exemplo.com").doesNotContain(HexFormat.of().formatHex(sha));
            // a memória é de 24 h depois da última falha; o TTL não pode ser menor nem ficar para sempre
            assertThat(redis.getExpire(chave)).isBetween(Duration.ofHours(23).toSeconds(), Duration.ofHours(25).toSeconds());
        }
        assertThat(medidas.get("fintrack.ratelimit.fallback").counter().count())
                .as("com o Redis de pé ninguém cai para a memória").isZero();
    }

    @Test
    void deve_apagar_do_redis_o_estado_quando_o_login_vale() {
        // prova: «zera no login certo» também no armazenamento · mata: chave zerada que fica
        String email = email();
        Set<String> antes = chaves();
        doContexto.reservar(email);

        doContexto.liberar(email);

        Set<String> sobraram = chaves();
        sobraram.removeAll(antes);
        assertThat(sobraram).isEmpty();
    }
}
