package com.fintrack.shared.scheduling;

import java.util.TimeZone;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Liga os jobs agendados e o lock na tabela {@code shedlock}, que deixa uma instância só rodar cada um (R11). */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
public class AgendamentoConfig {

    /** Sem {@code usingDbTime()}: nas colunas {@code timestamptz} ele grava o prazo deslocado pelo fuso da sessão. */
    @Bean
    LockProvider lockProvider(JdbcTemplate jdbc) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc).withTimeZone(TimeZone.getTimeZone("UTC")).build());
    }
}
