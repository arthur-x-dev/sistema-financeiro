package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.integrations.infrastructure.aggregator.http.ClienteHttp;
import com.fintrack.integrations.infrastructure.aggregator.http.Enderecos;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

/** Registro do conector {@code simulado}. As variáveis já foram conferidas na partida. */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
@ConditionalOnProperty(name = "fintrack.integrations.aggregator.provider", havingValue = "simulado")
class SimuladoConfig {

    @Bean
    BankConnector simuladoConnector(@Value("${fintrack.integrations.aggregator.base-url}") String base,
            @Value("${fintrack.integrations.aggregator.client-id}") String clientId,
            @Value("${fintrack.integrations.aggregator.client-secret}") String clientSecret,
            Clock relogio, JsonMapper json) {
        ClienteHttp cliente = new ClienteHttp(Simulado.ID.value(), Enderecos.base(base).orElseThrow(), relogio);
        return new SimuladoConnector(cliente, new SimuladoTokens(clientId, clientSecret, relogio, json), json);
    }

    @Bean
    WebhookVerifier simuladoWebhookVerifier(@Value("${fintrack.integrations.webhook.simulado.secret}") String atual,
            @Value("${fintrack.integrations.webhook.simulado.previous-secret:}") String anterior, JsonMapper json) {
        return new SimuladoWebhookVerifier(atual, anterior, json);
    }
}
