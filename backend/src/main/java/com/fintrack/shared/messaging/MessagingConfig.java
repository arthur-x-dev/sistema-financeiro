package com.fintrack.shared.messaging;

import java.util.ArrayList;
import java.util.List;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** A topologia do ADR-0001 (seção 5 e nota de 2026-12-30), declarada quando a primeira conexão abre. */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
public class MessagingConfig {

    public static final String EXCHANGE_DE_COMANDOS = "fintrack.integrations";
    public static final String EXCHANGE_DE_EVENTOS = "fintrack.events";

    private static final String EXCHANGE_DAS_MORTAS = "fintrack.integrations.dlx";
    private static final List<String> FILAS = List.of("integrations.webhook-received", "integrations.sync-requested",
            "integrations.import-requested");

    /**
     * Fila que já existe diferente não é apagada: a declaração falha, vai para o log e a aplicação segue. As
     * declarações do mesmo canal podem falhar junto.
     */
    @Bean
    RabbitAdmin amqpAdmin(ConnectionFactory conexoes) {
        RabbitAdmin admin = new RabbitAdmin(conexoes);
        admin.setIgnoreDeclarationExceptions(true);
        return admin;
    }

    @Bean
    Declarables topologia() {
        TopicExchange comandos = new TopicExchange(EXCHANGE_DE_COMANDOS);
        DirectExchange mortas = new DirectExchange(EXCHANGE_DAS_MORTAS);
        List<Declarable> tudo = new ArrayList<>(List.of(comandos, mortas, new TopicExchange(EXCHANGE_DE_EVENTOS)));
        for (String nome : FILAS) {
            Queue fila = QueueBuilder.durable(nome).deadLetterExchange(EXCHANGE_DAS_MORTAS).build();
            Queue dlq = QueueBuilder.durable(nome + ".dlq").build();
            tudo.add(fila);
            tudo.add(dlq);
            tudo.add(BindingBuilder.bind(fila).to(comandos).with(nome));
            // A morta leva a chave com que chegou, que é o nome da fila.
            tudo.add(BindingBuilder.bind(dlq).to(mortas).with(nome));
        }
        return new Declarables(tudo);
    }
}
