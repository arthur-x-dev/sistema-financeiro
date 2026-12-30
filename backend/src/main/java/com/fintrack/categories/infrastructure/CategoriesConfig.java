package com.fintrack.categories.infrastructure;

import com.fintrack.categories.application.CategorizationService;
import com.fintrack.categories.application.CategoryRuleService;
import com.fintrack.categories.application.CategoryService;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.ListCategories;
import com.fintrack.categories.application.port.in.ListCategoryRules;
import com.fintrack.categories.application.port.in.RenameCategory;
import com.fintrack.categories.application.port.in.UpdateCategoryRule;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fiação do módulo {@code categories}. */
@Configuration(proxyBeanMethods = false)
class CategoriesConfig {

    /** Fora do perfil {@code openapi} (sem banco): lá nada do que precisa de {@code JdbcTemplate}. */
    @Configuration(proxyBeanMethods = false)
    @Profile("!openapi")
    static class ComBanco {

        @Bean
        CategoryStore categoryStore(JdbcTemplate jdbc) {
            return new CategoryStoreJdbc(jdbc);
        }

        /** Uma instância para todas as portas de categoria. */
        @Bean
        CategoryService categoryService(CategoryStore categorias, TrilhaDeAuditoria trilha, Clock clock,
                PlatformTransactionManager transacoes, ApplicationEventPublisher eventos) {
            return new CategoryService(categorias, trilha, clock, new TransactionTemplate(transacoes), eventos);
        }

        @Bean
        CategoryRuleStore categoryRuleStore(JdbcTemplate jdbc) {
            return new CategoryRuleStoreJdbc(jdbc);
        }

        /** Uma instância para todas as portas de regra. */
        @Bean
        CategoryRuleService categoryRuleService(CategoryRuleStore regras, CategoryStore categorias,
                TrilhaDeAuditoria trilha, Clock clock, PlatformTransactionManager transacoes) {
            return new CategoryRuleService(regras, categorias, trilha, clock, new TransactionTemplate(transacoes));
        }

        @Bean
        CategorizationService categorizationService(CategoryRuleStore regras, CategoryStore categorias) {
            return new CategorizationService(regras, categorias);
        }

        @Bean
        ExclusaoDasRegrasJdbc exclusaoDasRegras(JdbcTemplate jdbc, Clock clock) {
            return new ExclusaoDasRegrasJdbc(jdbc, clock);
        }

        @Bean
        ExpurgoDasCategoriasJdbc expurgoDasCategorias(JdbcTemplate jdbc) {
            return new ExpurgoDasCategoriasJdbc(jdbc);
        }
    }

    /** O contrato do OpenAPI não precisa do caso de uso funcionando: o controller só precisa existir. */
    @Configuration(proxyBeanMethods = false)
    @Profile("openapi")
    static class SemBanco {

        @Bean
        ListCategories listCategories() {
            return consulta -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        CreateCategory createCategory() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        RenameCategory renameCategory() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        DeleteCategory deleteCategory() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        ListCategoryRules listCategoryRules() {
            return consulta -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        CreateCategoryRule createCategoryRule() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        UpdateCategoryRule updateCategoryRule() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }

        @Bean
        DeleteCategoryRule deleteCategoryRule() {
            return comando -> {
                throw new UnsupportedOperationException("sem banco no perfil openapi");
            };
        }
    }
}
