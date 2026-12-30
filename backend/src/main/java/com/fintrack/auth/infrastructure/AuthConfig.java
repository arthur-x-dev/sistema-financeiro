package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.AuthenticateService;
import com.fintrack.auth.application.ChangeOwnPasswordService;
import com.fintrack.auth.application.DeleteOwnAccountService;
import com.fintrack.auth.application.ForgotPasswordService;
import com.fintrack.auth.application.LoginService;
import com.fintrack.auth.application.LogoutService;
import com.fintrack.auth.application.PurgeExpiredTokensService;
import com.fintrack.auth.application.RefreshService;
import com.fintrack.auth.application.RequestOwnDataExportService;
import com.fintrack.auth.application.ResetPasswordService;
import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.ChangeOwnPassword;
import com.fintrack.auth.application.port.in.DeleteOwnAccount;
import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.PurgeExpiredTokens;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RequestOwnDataExport;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.AccessTokenVerifier;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.AvisoDeRedefinicao;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.CacheDeRevogados;
import com.fintrack.auth.application.port.out.DadosDeAutenticacao;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RastrosDeTentativas;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.notifications.application.port.in.NotificationSender;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.users.application.port.in.ChangePassword;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.FindActiveUserByEmail;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.RequestAccountDeletion;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.VerifyCredentials;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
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
        AccessTokenVerifier accessTokenVerifier(@Value("${fintrack.jwt.private-key:}") String chave,
                @Value("${fintrack.jwt.key-id:}") String kid, Clock clock) {
            return comChave(kid, () -> new Es256AccessTokenVerifier(chave, kid, clock));
        }

        @Bean
        AccessTokensRevogados accessTokensRevogados(JdbcTemplate jdbc) {
            return new AccessTokensRevogadosJdbc(jdbc);
        }

        @Bean
        CacheDeRevogados cacheDeRevogados(StringRedisTemplate redis, Clock clock) {
            return new CacheDeRevogadosNoRedis(redis, clock);
        }

        @Bean
        Authenticate authenticate(AccessTokenVerifier verificador, CacheDeRevogados cache,
                AccessTokensRevogados revogados, FindActiveUser usuarios) {
            return new AuthenticateService(verificador, cache, revogados, usuarios);
        }

        @Bean
        Logout logout(RefreshTokenStore tokens, AccessTokensRevogados revogados, CacheDeRevogados cache,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes) {
            return new LogoutService(tokens, revogados, cache, trilha, clock, new TransactionTemplate(transacoes));
        }

        @Bean
        PurgeExpiredTokens purgeExpiredTokens(AccessTokensRevogados acessos, RefreshTokenStore sessoes,
                PasswordResetTokenStore redefinicoes, Clock clock) {
            return new PurgeExpiredTokensService(acessos, sessoes, redefinicoes, clock);
        }

        @Bean
        LimpezaDeTokens limpezaDeTokens(PurgeExpiredTokens expurgo) {
            return new LimpezaDeTokens(expurgo);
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

        @Bean
        PasswordResetTokenStore passwordResetTokenStore(JdbcTemplate jdbc) {
            return new PasswordResetTokenStoreJdbc(jdbc);
        }

        @Bean
        AvisoDeRedefinicao avisoDeRedefinicao(NotificationSender correio, MessageSource mensagens,
                @Value("${fintrack.app.base-url:}") String base) {
            return new AvisoDeRedefinicaoPorEmail(correio, mensagens, base);
        }

        @Bean
        FilaDeEnvio filaDeEnvio() {
            return new FilaDeEnvio();
        }

        @Bean
        RequestPasswordReset requestPasswordReset(LimiteDeTaxa limite, FilaDeEnvio fila, FindActiveUserByEmail usuarios,
                PasswordResetTokenStore tokens, AvisoDeRedefinicao aviso, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes) {
            return new ForgotPasswordService(limite, fila::enfileirar, usuarios, tokens, aviso, trilha, clock,
                    new TransactionTemplate(transacoes));
        }

        @Bean
        ResetPassword resetPassword(PasswordResetTokenStore tokens, ChangePassword senhas, RefreshTokenStore sessoes,
                BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes) {
            return new ResetPasswordService(tokens, senhas, sessoes, bloqueio, trilha, clock,
                    new TransactionTemplate(transacoes));
        }

        @Bean
        ChangeOwnPassword changeOwnPassword(OwnPassword senhas, PasswordResetTokenStore links, RefreshTokenStore sessoes,
                AccessTokenIssuer emissor, BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes) {
            return new ChangeOwnPasswordService(senhas, links, sessoes, emissor, bloqueio, trilha, clock,
                    new TransactionTemplate(transacoes));
        }

        @Bean
        DeleteOwnAccount deleteOwnAccount(OwnPassword senhas, RequestAccountDeletion conta,
                PasswordResetTokenStore links, RefreshTokenStore sessoes, BloqueioDeLogin bloqueio,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes) {
            return new DeleteOwnAccountService(senhas, conta, links, sessoes, bloqueio, trilha, clock,
                    new TransactionTemplate(transacoes));
        }

        @Bean
        RequestOwnDataExport requestOwnDataExport(OwnPassword senhas, RequestDataExport exportacao,
                BloqueioDeLogin bloqueio, TrilhaDeAuditoria trilha) {
            return new RequestOwnDataExportService(senhas, exportacao, bloqueio, trilha);
        }

        @Bean
        DadosDeAutenticacao dadosDeAutenticacao(JdbcTemplate jdbc) {
            return new DadosDeAutenticacaoJdbc(jdbc);
        }

        @Bean
        ExpurgoDaAutenticacao expurgoDaAutenticacao(DadosDeAutenticacao dados, RastrosDeTentativas rastros) {
            return new ExpurgoDaAutenticacao(dados, rastros);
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

        @Bean
        Logout logout() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RequestPasswordReset requestPasswordReset() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        Authenticate authenticate() {
            return token -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ChangeOwnPassword changeOwnPassword() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        DeleteOwnAccount deleteOwnAccount() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RequestOwnDataExport requestOwnDataExport() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ResetPassword resetPassword() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }
    }

    static AccessTokenIssuer emissor(String chave, String kid) {
        return comChave(kid, () -> new Es256AccessTokenIssuer(chave, kid));
    }

    private static <T> T comChave(String kid, Supplier<T> fabrica) {
        if (kid == null || kid.isBlank()) {
            throw new IllegalStateException("FINTRACK_JWT_KEY_ID nao pode ficar em branco");
        }
        try {
            return fabrica.get();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("FINTRACK_JWT_PRIVATE_KEY ausente ou invalida: use o PEM PKCS#8 de uma "
                    + "chave EC P-256 em base64", e);
        }
    }
}
