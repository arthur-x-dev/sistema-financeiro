package com.fintrack.categories.infrastructure;

import com.fintrack.users.domain.event.AccountPurging;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Apaga as categorias de uma conta expurgada e as regras delas, inclusive as excluídas, na transação de quem publica. Um
 * ouvinte só, para a ordem não depender de qual rode primeiro.
 */
class ExpurgoDasCategoriasJdbc {

    // antes das categorias, porque a chave estrangeira é restrict
    private static final String APAGA_REGRAS = "delete from category_rules where user_id = ?";

    // as filhas primeiro, porque a chave estrangeira do pai é restrict
    private static final String APAGA_FILHAS = "delete from categories where user_id = ? and parent_id is not null";

    private static final String APAGA = "delete from categories where user_id = ?";

    private final JdbcTemplate jdbc;

    ExpurgoDasCategoriasJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        jdbc.update(APAGA_REGRAS, evento.userId());
        jdbc.update(APAGA_FILHAS, evento.userId());
        jdbc.update(APAGA, evento.userId());
    }
}
