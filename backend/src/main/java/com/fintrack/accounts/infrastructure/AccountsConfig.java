package com.fintrack.accounts.infrastructure;

import com.fintrack.accounts.application.AccountService;
import com.fintrack.accounts.application.port.in.CreateAccount;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.ListAccounts;
import com.fintrack.accounts.application.port.in.ListInstitutions;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import io.swagger.v3.oas.models.media.Schema;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
public class AccountsConfig {

    /**
     * O {@code null} do {@code PATCH} limpa o limite, e a anotação não sabe dizer «dinheiro ou nulo»: ao lado do
     * {@code $ref}, um tipo nulo seria uma exigência a mais, e não uma alternativa.
     */
    @Bean
    OpenApiCustomizer limiteAnulavelNaEdicao() {
        return api -> {
            Map<String, Schema> campos = api.getComponents().getSchemas().get("UpdateAccountRequest").getProperties();
            Schema<?> limite = campos.get("creditLimit");
            Schema<?> nulo = new Schema<>();
            nulo.addType("null");
            campos.put("creditLimit", new Schema<>().oneOf(List.of(new Schema<>().$ref(limite.get$ref()), nulo))
                    .description(limite.getDescription()));
        };
    }

    /** Fora do perfil {@code openapi} (sem banco): lá nada do que precisa de {@code JdbcTemplate}. */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        AccountStore accountStore(JdbcTemplate jdbc) {
            return new AccountStoreJdbc(jdbc);
        }

        @Bean
        InstitutionStore institutionStore(JdbcTemplate jdbc) {
            return new InstitutionStoreJdbc(jdbc);
        }

        /** Uma instância para todas as portas de conta. */
        @Bean
        AccountService accountService(AccountStore contas, InstitutionStore instituicoes, TrilhaDeAuditoria trilha,
                Clock clock, PlatformTransactionManager transacoes, ApplicationEventPublisher eventos) {
            return new AccountService(contas, instituicoes, trilha, clock, new TransactionTemplate(transacoes),
                    eventos);
        }

        @Bean
        ListInstitutions listInstitutions(InstitutionStore instituicoes) {
            return instituicoes::list;
        }

        @Bean
        ExpurgoDasContas expurgoDasContas(AccountStore contas) {
            return new ExpurgoDasContas(contas);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        private static final String SEM_BANCO = "sem banco no perfil openapi";

        @Bean
        CreateAccount createAccount() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        FindAccount findAccount() {
            return (usuario, id) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListAccounts listAccounts() {
            return (usuario, tipo, pagina) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        UpdateAccount updateAccount() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        DeleteAccount deleteAccount() {
            return (usuario, id, ip) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListInstitutions listInstitutions() {
            return pagina -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }
    }
}
