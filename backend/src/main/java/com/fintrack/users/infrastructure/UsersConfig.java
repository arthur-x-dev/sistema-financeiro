package com.fintrack.users.infrastructure;

import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.users.application.AccountDeletionService;
import com.fintrack.users.application.ChangePasswordService;
import com.fintrack.users.application.ConsentService;
import com.fintrack.users.application.DataExportService;
import com.fintrack.users.application.OwnPasswordService;
import com.fintrack.users.application.RegisterUserService;
import com.fintrack.users.application.SignupMode;
import com.fintrack.users.application.UpdateProfileService;
import com.fintrack.users.application.VerifyCredentialsService;
import com.fintrack.users.application.admin.ListUsersService;
import com.fintrack.users.application.port.in.ChangePassword;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.FindActiveUserByEmail;
import com.fintrack.users.application.port.in.FindDataExport;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.GrantConsent;
import com.fintrack.users.application.port.in.ListConsents;
import com.fintrack.users.application.port.in.ListUsers;
import com.fintrack.users.application.port.in.OwnPassword;
import com.fintrack.users.application.port.in.ProcessDataExports;
import com.fintrack.users.application.port.in.PurgeDeletedAccounts;
import com.fintrack.users.application.port.in.RegisterUser;
import com.fintrack.users.application.port.in.RequestAccountDeletion;
import com.fintrack.users.application.port.in.RequestDataExport;
import com.fintrack.users.application.port.in.RevokeConsent;
import com.fintrack.users.application.port.in.UpdateProfile;
import com.fintrack.users.application.port.in.VerifyCredentials;
import com.fintrack.users.application.port.out.AccountDeletionStore;
import com.fintrack.users.application.port.out.ColetorDeDados;
import com.fintrack.users.application.port.out.ConsentStore;
import com.fintrack.users.application.port.out.DataExportStore;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserDirectory;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fiação do módulo {@code users}. O modo do cadastro e a versão da política são lidos aqui e a partida FALHA se estiverem
 * errados: um erro de digitação que caísse em «aberto» escancararia o cadastro em produção, e consentimento sem versão de
 * política não prova nada. As mensagens citam a variável de ambiente (e são ASCII).
 */
@Configuration(proxyBeanMethods = false)
class UsersConfig {

    @Bean
    PasswordHasher passwordHasher() {
        return new Argon2PasswordHasher();
    }

    /** Fora do perfil {@code openapi} (sem banco): lá nada do que precisa de {@code JdbcTemplate}. */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        UserStore userStore(JdbcTemplate jdbc) {
            return new UserStoreJdbc(jdbc);
        }

        @Bean
        UserDirectory userDirectory(JdbcTemplate jdbc) {
            return new UserDirectoryJdbc(jdbc);
        }

        @Bean
        ListUsers listUsers(UserDirectory contas, TrilhaDeAuditoria trilha) {
            return new ListUsersService(contas, trilha);
        }

        @Bean
        VerifyCredentials verifyCredentials(UserStore usuarios, PasswordHasher hasher) {
            return new VerifyCredentialsService(usuarios, hasher);
        }

        @Bean
        FindActiveUser findActiveUser(UserStore usuarios) {
            return usuarios::buscarAtivo;
        }

        @Bean
        FindProfile findProfile(UserStore usuarios) {
            return usuarios::buscarPerfil;
        }

        @Bean
        FindActiveUserByEmail findActiveUserByEmail(UserStore usuarios) {
            return usuarios::buscarContatoAtivo;
        }

        @Bean
        ChangePassword changePassword(UserStore usuarios, PasswordHasher hasher, Clock clock) {
            return new ChangePasswordService(usuarios, hasher, clock);
        }

        @Bean
        OwnPassword ownPassword(UserStore usuarios, PasswordHasher hasher, Clock clock) {
            return new OwnPasswordService(usuarios, hasher, clock);
        }

        @Bean
        UpdateProfile updateProfile(UserStore usuarios, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes) {
            return new UpdateProfileService(usuarios, trilha, clock, new TransactionTemplate(transacoes));
        }

        @Bean
        ConsentStore consentStore(JdbcTemplate jdbc) {
            return new ConsentStoreJdbc(jdbc);
        }

        /** Uma instância para as três portas de consentimento. */
        @Bean
        ConsentService consentService(ConsentStore consentimentos, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes, ApplicationEventPublisher eventos,
                @Value("${fintrack.consent.policy-version:}") String versaoDaPolitica) {
            return new ConsentService(consentimentos, trilha, clock, new TransactionTemplate(transacoes), eventos,
                    versaoDaPolitica(versaoDaPolitica));
        }

        @Bean
        DataExportStore dataExportStore(JdbcTemplate jdbc) {
            return new DataExportStoreJdbc(jdbc);
        }

        @Bean
        ColetorDeDados coletorDeDados(JdbcTemplate jdbc) {
            return new ColetorDeDadosJdbc(jdbc);
        }

        /** Uma instância para as três portas de exportação. */
        @Bean
        DataExportService dataExportService(DataExportStore exportacoes, ColetorDeDados coletor,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes, UserStore usuarios) {
            return new DataExportService(exportacoes, coletor, trilha, clock, new TransactionTemplate(transacoes),
                    usuarios);
        }

        @Bean
        GeracaoDeExportacoes geracaoDeExportacoes(ProcessDataExports processo) {
            return new GeracaoDeExportacoes(processo);
        }

        @Bean
        AccountDeletionStore accountDeletionStore(JdbcTemplate jdbc) {
            return new AccountDeletionStoreJdbc(jdbc);
        }

        /** Uma instância para o pedido e o expurgo. */
        @Bean
        AccountDeletionService accountDeletionService(AccountDeletionStore contas, TrilhaDeAuditoria trilha,
                Clock clock, PlatformTransactionManager transacoes, ApplicationEventPublisher eventos) {
            return new AccountDeletionService(contas, trilha, clock, new TransactionTemplate(transacoes), eventos);
        }

        @Bean
        ExpurgoDeContas expurgoDeContas(PurgeDeletedAccounts expurgo) {
            return new ExpurgoDeContas(expurgo);
        }

        @Bean
        RegisterUser registerUser(UserStore usuarios, PasswordHasher hasher, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes, ApplicationEventPublisher eventos,
                @Value("${fintrack.signup.mode:}") String modo,
                @Value("${fintrack.consent.policy-version:}") String versaoDaPolitica) {
            return new RegisterUserService(usuarios, hasher, trilha, clock, new TransactionTemplate(transacoes), eventos,
                    modoDoCadastro(modo), versaoDaPolitica(versaoDaPolitica));
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        @Bean
        RegisterUser registerUser() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ListUsers listUsers() {
            return consulta -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ListConsents listConsents() {
            return usuario -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        GrantConsent grantConsent() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RevokeConsent revokeConsent() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RequestDataExport requestDataExport() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        FindDataExport findDataExport() {
            return (usuario, id) -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ProcessDataExports processDataExports() {
            return () -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RequestAccountDeletion requestAccountDeletion() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        PurgeDeletedAccounts purgeDeletedAccounts() {
            return () -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        UpdateProfile updateProfile() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        FindProfile findProfile() {
            return id -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }
    }

    static SignupMode modoDoCadastro(String valor) {
        try {
            return SignupMode.valueOf(valor);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "FINTRACK_SIGNUP_MODE invalido: use exatamente OPEN ou FIRST_USER_ONLY", e);
        }
    }

    static String versaoDaPolitica(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalStateException("FINTRACK_CONSENT_POLICY_VERSION nao pode ficar em branco");
        }
        return valor;
    }
}
