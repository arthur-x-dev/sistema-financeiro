package com.fintrack.integrations.infrastructure.crypto;

import com.fintrack.integrations.domain.port.CredentialCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Fiação do cofre. Sem nenhuma das duas variáveis não há cofre e a aplicação sobe; com alguma, as duas têm de valer ou
 * a partida falha.
 */
@Configuration(proxyBeanMethods = false)
class CredentialCipherConfig {

    private static final String CHAVES = "fintrack.integrations.crypto.keys";
    private static final String ATIVA = "fintrack.integrations.crypto.active-key-id";

    @Bean
    @Conditional(AlgumaVariavel.class)
    CredentialCipher credentialCipher(@Value("${" + CHAVES + ":}") String chaves,
            @Value("${" + ATIVA + ":}") String ativa) {
        return new AesGcmCredentialCipher(chaves, ativa);
    }

    static final class AlgumaVariavel implements Condition {

        @Override
        public boolean matches(ConditionContext contexto, AnnotatedTypeMetadata metadados) {
            var ambiente = contexto.getEnvironment();
            return !ambiente.getProperty(CHAVES, "").isBlank() || !ambiente.getProperty(ATIVA, "").isBlank();
        }
    }
}
