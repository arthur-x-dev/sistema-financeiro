package com.fintrack.integrations.infrastructure.webhook;

import com.fintrack.integrations.application.WebhookProcessingService;
import com.fintrack.integrations.application.WebhookReceptionService;
import com.fintrack.integrations.application.port.in.ProcessWebhook;
import com.fintrack.integrations.application.port.in.PurgeWebhookEvents;
import com.fintrack.integrations.application.port.in.ReceiveWebhook;
import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.application.port.out.WebhookStore;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.shared.problem.FabricaDeProblemas;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.models.examples.Example;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Fiação do webhook. */
@Configuration(proxyBeanMethods = false)
class WebhookConfig {

    private static final String ROTA = "/api/v1/webhooks/{provider}";

    /**
     * O 400 desta rota é {@code request-rejected}, e não o {@code validation} que o contrato põe por padrão. Sai da mesma
     * fábrica do erro de verdade, e vale antes ou depois do preenchimento padrão.
     */
    @Bean
    OpenApiCustomizer exemploDoAvisoIlegivel(FabricaDeProblemas fabrica) {
        return contrato -> {
            if (contrato.getPaths() == null || contrato.getPaths().get(ROTA) == null) {
                return;
            }
            var problema = fabrica.criar(HttpStatus.BAD_REQUEST, "request-rejected", "/api/v1/webhooks/simulado",
                    Locale.forLanguageTag("pt-BR"));
            problema.setProperty("correlationId", "7b0e5f2a-1c3d-4e5f-8a9b-0c1d2e3f4a5b");
            contrato.getPaths().get(ROTA).getPost().getResponses().get("400").getContent()
                    .get("application/problem+json")
                    .setExamples(Map.of("request-rejected", new Example().value(fabrica.comoMapa(problema))));
        };
    }

    /** Fora do perfil {@code openapi} (sem banco e sem broker). */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        WebhookStore webhookStore(JdbcTemplate jdbc, JsonMapper json) {
            return new WebhookStoreJdbc(jdbc, json);
        }

        @Bean
        WebhookReceptionService webhookReceptionService(Optional<WebhookVerifier> verificador, WebhookStore avisos,
                Outbox outbox, Clock clock, PlatformTransactionManager gerente, MeterRegistry medidas) {
            return new WebhookReceptionService(verificador, avisos, outbox, clock, new TransactionTemplate(gerente),
                    medidas);
        }

        /** Uma instância para o consumo e a retenção. */
        @Bean
        WebhookProcessingService webhookProcessingService(WebhookStore avisos, LinkedConnections conexoes,
                Optional<BankConnector> conector, Optional<CredentialCipher> cofre, TrilhaDeAuditoria trilha,
                Outbox outbox, Clock clock, PlatformTransactionManager gerente) {
            return new WebhookProcessingService(avisos, conexoes, conector, cofre, trilha, outbox, clock,
                    new TransactionTemplate(gerente));
        }

        @Bean
        ConsumidorDeWebhooks consumidorDeWebhooks(ProcessWebhook processamento, JsonMapper json) {
            return new ConsumidorDeWebhooks(processamento, json);
        }

        @Bean
        ExpurgoDosWebhooks expurgoDosWebhooks(PurgeWebhookEvents expurgo) {
            return new ExpurgoDosWebhooks(expurgo);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        @Bean
        ReceiveWebhook receiveWebhook() {
            return new ReceiveWebhook() {
                @Override
                public boolean accepts(String provider) {
                    throw new UnsupportedOperationException("sem banco no perfil openapi");
                }

                @Override
                public Receipt receive(String provider, WebhookHeaders headers, byte[] rawBody) {
                    throw new UnsupportedOperationException("sem banco no perfil openapi");
                }
            };
        }
    }
}
