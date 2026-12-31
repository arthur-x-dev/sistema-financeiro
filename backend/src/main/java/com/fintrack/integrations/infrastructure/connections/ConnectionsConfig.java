package com.fintrack.integrations.infrastructure.connections;

import com.fintrack.integrations.application.ConnectionService;
import com.fintrack.integrations.application.port.in.FindConnection;
import com.fintrack.integrations.application.port.in.ListConnections;
import com.fintrack.integrations.application.port.in.ListProviders;
import com.fintrack.integrations.application.port.in.StartConnection;
import com.fintrack.integrations.application.port.out.ConnectionStore;
import com.fintrack.integrations.application.port.out.LinkedConnections;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.ListConsents;
import java.net.URI;
import java.time.Clock;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fiação das conexões bancárias. */
@Configuration(proxyBeanMethods = false)
class ConnectionsConfig {

    /** Para onde o provedor devolve a pessoa. É montado aqui e nunca vem do pedido. */
    private static final String VOLTA = "/conexoes";

    /** Fora do perfil {@code openapi} (sem banco). */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        ConnectionStore connectionStore(JdbcTemplate jdbc) {
            return new ConnectionStoreJdbc(jdbc);
        }

        @Bean
        LinkedConnections linkedConnections(JdbcTemplate jdbc) {
            return new LinkedConnectionsJdbc(jdbc);
        }

        /** Uma instância para as quatro portas. Sem conector ou sem cofre, a aplicação sobe assim mesmo. */
        @Bean
        ConnectionService connectionService(ConnectionStore conexoes, Optional<BankConnector> conector,
                Optional<CredentialCipher> cofre, ListConsents consentimentos, FindActiveUser usuarios,
                TrilhaDeAuditoria trilha, Outbox outbox, Clock clock, PlatformTransactionManager gerente,
                @Value("${fintrack.app.base-url:}") String base) {
            String semBarra = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
            return new ConnectionService(conexoes, conector, cofre, consentimentos, usuarios, trilha, outbox, clock,
                    new TransactionTemplate(gerente), URI.create(semBarra + VOLTA));
        }

        @Bean
        ExpurgoDasConexoes expurgoDasConexoes(JdbcTemplate jdbc) {
            return new ExpurgoDasConexoes(jdbc);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        private static final String SEM_BANCO = "sem banco no perfil openapi";

        @Bean
        StartConnection startConnection() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListConnections listConnections() {
            return (usuario, estado, pagina) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        FindConnection findConnection() {
            return (usuario, id) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListProviders listProviders() {
            return () -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }
    }
}
