package com.fintrack.transactions.infrastructure;

import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.FindCategory;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.outbox.Outbox;
import com.fintrack.transactions.application.IngestionService;
import com.fintrack.transactions.application.TagListService;
import com.fintrack.transactions.application.TransactionSearchService;
import com.fintrack.transactions.application.TransactionService;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.CreateTransfer;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.IngestTransactions;
import com.fintrack.transactions.application.port.in.ListTags;
import com.fintrack.transactions.application.port.in.PostDueTransactions;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.application.port.out.IngestionStore;
import com.fintrack.transactions.application.port.out.TagSearch;
import com.fintrack.transactions.application.port.out.TransactionSearch;
import com.fintrack.transactions.application.port.out.TransactionStore;
import com.fintrack.transactions.application.RecurrenceService;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.DeleteRecurrence;
import com.fintrack.transactions.application.port.in.GenerateDueTransactions;
import com.fintrack.transactions.application.port.in.ListRecurrences;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import com.fintrack.transactions.application.port.out.RecurrenceStore;
import com.fintrack.users.application.port.in.FindProfile;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fiação do módulo {@code transactions}. */
@Configuration(proxyBeanMethods = false)
class TransactionsConfig {

    /** Fora do perfil {@code openapi} (sem banco): lá nada do que precisa de {@code JdbcTemplate}. */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        TransactionStore transactionStore(JdbcTemplate jdbc, Clock clock) {
            return new TransactionStoreJdbc(jdbc, clock);
        }

        /** Uma instância para as sete portas de transação. */
        @Bean
        TransactionService transactionService(TransactionStore transacoes, FindAccount contas, MoveBalance saldos,
                LockCategory categorias, Categorizer motor, LearnCategory aprendizado, FindProfile perfis,
                TrilhaDeAuditoria trilha, Outbox outbox, Clock clock, PlatformTransactionManager gerente) {
            return new TransactionService(transacoes, contas, saldos, categorias, motor, aprendizado, perfis, trilha,
                    outbox, clock, new TransactionTemplate(gerente));
        }

        @Bean
        IngestionStore ingestionStore(JdbcTemplate jdbc) {
            return new IngestionStoreJdbc(jdbc);
        }

        @Bean
        IngestTransactions ingestTransactions(IngestionStore linhas, FindAccount contas, MoveBalance saldos,
                Categorizer motor, FindProfile perfis, TrilhaDeAuditoria trilha, Outbox outbox, Clock clock,
                PlatformTransactionManager gerente) {
            return new IngestionService(linhas, contas, saldos, motor, perfis, trilha, outbox, clock,
                    new TransactionTemplate(gerente));
        }

        @Bean
        EfetivacaoDeTransacoes efetivacaoDeTransacoes(PostDueTransactions efetivacao) {
            return new EfetivacaoDeTransacoes(efetivacao);
        }

        @Bean
        RecurrenceStore recurrenceStore(JdbcTemplate jdbc) {
            return new RecurrenceStoreJdbc(jdbc);
        }

        /** Uma instância para as cinco portas de recorrência. */
        @Bean
        RecurrenceService recurrenceService(RecurrenceStore recorrencias, FindAccount contas, MoveBalance saldos,
                LockCategory categorias, FindProfile perfis, CreateTransaction lancamento, TrilhaDeAuditoria trilha,
                Clock clock, PlatformTransactionManager gerente) {
            return new RecurrenceService(recorrencias, contas, saldos, categorias, perfis, lancamento, trilha, clock,
                    new TransactionTemplate(gerente));
        }

        @Bean
        GeracaoDeRecorrencias geracaoDeRecorrencias(GenerateDueTransactions geracao) {
            return new GeracaoDeRecorrencias(geracao);
        }

        @Bean
        TransactionSearch transactionSearch(JdbcTemplate jdbc) {
            return new TransactionSearchJdbc(jdbc);
        }

        @Bean
        SearchTransactions searchTransactions(TransactionSearch transacoes, FindAccount contas,
                FindCategory categorias, FindProfile perfis) {
            return new TransactionSearchService(transacoes, contas, categorias, perfis);
        }

        @Bean
        TagSearch tagSearch(JdbcTemplate jdbc) {
            return new TagSearchJdbc(jdbc);
        }

        @Bean
        ListTags listTags(TagSearch tags) {
            return new TagListService(tags);
        }

        @Bean
        OuvintesDasTransacoesJdbc ouvintesDasTransacoes(TransactionStore transacoes,
                RecurrenceStore recorrencias, Clock clock) {
            return new OuvintesDasTransacoesJdbc(transacoes, recorrencias, clock);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        private static final String SEM_BANCO = "sem banco no perfil openapi";

        @Bean
        CreateTransaction createTransaction() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        CreateTransfer createTransfer() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        FindTransaction findTransaction() {
            return (usuario, id) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        SearchTransactions searchTransactions() {
            return consulta -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListTags listTags() {
            return (usuario, pagina) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        UpdateTransaction updateTransaction() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        CategorizeTransaction categorizeTransaction() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        DeleteTransaction deleteTransaction() {
            return (usuario, id, ip) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        CreateRecurrence createRecurrence() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        ListRecurrences listRecurrences() {
            return (usuario, pagina) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        UpdateRecurrence updateRecurrence() {
            return comando -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }

        @Bean
        DeleteRecurrence deleteRecurrence() {
            return (usuario, id, ip) -> {
                throw new UnsupportedOperationException(SEM_BANCO);
            };
        }
    }
}
