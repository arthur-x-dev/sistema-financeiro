package com.fintrack.shared.audit;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Fiação da trilha. Fora do perfil {@code openapi} (sem banco): lá nada disto, nem a exigência da chave. */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class TrilhaDeAuditoriaConfig {

    @Bean
    IpHmac ipHmac(@Value("${fintrack.audit.ip-hmac-key:}") String chave) {
        try {
            return new IpHmac(chave);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("FINTRACK_AUDIT_IP_HMAC_KEY ausente ou curta: " + e.getMessage(), e);
        }
    }

    @Bean
    TrilhaDeAuditoria trilhaDeAuditoria(JdbcTemplate jdbc, Clock clock, IpHmac ipHmac, JsonMapper json) {
        return new TrilhaDeAuditoriaJdbc(jdbc, clock, ipHmac, json);
    }
}
