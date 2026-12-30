package com.fintrack.shared.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Fiação do outbox. Fora do perfil {@code openapi} (sem banco e sem broker). */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class OutboxConfig {

    @Bean
    OutboxJdbc outbox(JdbcTemplate jdbc, Clock clock, JsonMapper json) {
        return new OutboxJdbc(jdbc, clock, json);
    }

    @Bean
    OutboxRelay outboxRelay(OutboxStore store, MessagePublisher publisher, PlatformTransactionManager transacoes,
            Clock clock) {
        return new OutboxRelay(store, publisher, new TransactionTemplate(transacoes), clock);
    }

    @Bean
    PublicacaoDoOutbox publicacaoDoOutbox(OutboxRelay relay) {
        return new PublicacaoDoOutbox(relay);
    }

    /** O broker parado aparece aqui, já que ele não derruba a saúde. */
    @Bean
    MeterBinder medidasDoOutbox(OutboxJdbc outbox) {
        return registro -> {
            Gauge.builder("fintrack.outbox.pendentes", outbox, OutboxJdbc::pendentes).register(registro);
            Gauge.builder("fintrack.outbox.idade.do.mais.antigo", outbox,
                            o -> o.idadeDoMaisAntigo().toMillis() / 1000.0)
                    .baseUnit("seconds").register(registro);
        };
    }
}
