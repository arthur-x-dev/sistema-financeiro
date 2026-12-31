package com.fintrack.integrations.infrastructure;

import com.fintrack.integrations.infrastructure.aggregator.EscolhaDoAgregador;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Fiação da escolha do agregador. Cada adaptador se registra pela própria configuração; aqui ficam só as recusas de
 * partida, antes de qualquer bean nascer. O perfil {@code openapi} não monta agregador nem pede variável.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class IntegrationsConfig {

    @Bean
    static BeanFactoryPostProcessor conferenciaDoAgregador(Environment ambiente) {
        return fabrica -> EscolhaDoAgregador.conferir(nome -> ambiente.getProperty(nome, ""),
                ambiente.acceptsProfiles(Profiles.of("prod")));
    }
}
