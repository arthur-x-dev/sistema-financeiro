package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.LoginService;
import com.fintrack.auth.application.RefreshService;
import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fiação do módulo {@code auth}. Sem chave ou sem {@code kid} a partida FALHA, com o nome da variável de ambiente (e em
 * ASCII): não há chave padrão nem efêmera.
 */
@Configuration(proxyBeanMethods = false)
class AuthConfig {

    /** Fora do perfil {@code openapi} (sem banco): lá nada disto, nem a exigência da chave. */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        AccessTokenIssuer accessTokenIssuer(@Value("${fintrack.jwt.private-key:}") String chave,
                @Value("${fintrack.jwt.key-id:}") String kid) {
            return emissor(chave, kid);
        }

        @Bean
        RefreshTokenStore refreshTokenStore(JdbcTemplate jdbc) {
            return new RefreshTokenStoreJdbc(jdbc);
        }

        @Bean
        Login login(VerifyCredentials credenciais, RefreshTokenStore tokens, AccessTokenIssuer emissor,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes, LimiteDeTaxa limite,
                BloqueioDeLogin bloqueio) {
            return new LoginService(credenciais, tokens, emissor, trilha, clock, new TransactionTemplate(transacoes),
                    limite, bloqueio);
        }

        @Bean
        Refresh refresh(FindActiveUser usuarios, RefreshTokenStore tokens, AccessTokenIssuer emissor,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes) {
            return new RefreshService(usuarios, tokens, emissor, trilha, clock, new TransactionTemplate(transacoes));
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        @Bean
        Login login() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        Refresh refresh() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }
    }

    static AccessTokenIssuer emissor(String chave, String kid) {
        if (kid == null || kid.isBlank()) {
            throw new IllegalStateException("FINTRACK_JWT_KEY_ID nao pode ficar em branco");
        }
        try {
            return new Es256AccessTokenIssuer(chave, kid);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("FINTRACK_JWT_PRIVATE_KEY ausente ou invalida: use o PEM PKCS#8 de uma "
                    + "chave EC P-256 em base64", e);
        }
    }
}
