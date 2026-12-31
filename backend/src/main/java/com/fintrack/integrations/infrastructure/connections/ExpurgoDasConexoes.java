package com.fintrack.integrations.infrastructure.connections;

import com.fintrack.users.domain.event.AccountPurging;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

/** O que {@code integrations} apaga de um usuário expurgado, na thread e na transação de quem publica. */
class ExpurgoDasConexoes {

    private static final String EXPURGA_OS_AVISOS = "delete from webhook_events where user_id = ?";

    private static final String EXPURGA = "delete from bank_connections where user_id = ?";

    private final JdbcTemplate jdbc;

    ExpurgoDasConexoes(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        // os avisos primeiro: a chave estrangeira deles é restrict
        jdbc.update(EXPURGA_OS_AVISOS, evento.userId());
        jdbc.update(EXPURGA, evento.userId());
    }
}
