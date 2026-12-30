package com.fintrack.categories.infrastructure;

import com.fintrack.categories.domain.event.CategoryDeleted;
import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

/** A categoria excluída leva as regras dela, na transação de quem publica e já com a categoria travada. */
class ExclusaoDasRegrasJdbc {

    private static final String EXCLUI = "update category_rules set deleted_at = ?, updated_at = ?, "
            + "version = version + 1 where category_id = ? and user_id = ? and deleted_at is null";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    ExclusaoDasRegrasJdbc(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @EventListener
    public void aoExcluirCategoria(CategoryDeleted evento) {
        Timestamp quando = Timestamp.from(clock.instant());
        jdbc.update(EXCLUI, quando, quando, evento.categoryId(), evento.userId());
    }
}
