package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.out.TagSearch;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** As tags em uso, por JDBC. O SQL é só de constantes. */
class TagSearchJdbc implements TagSearch {

    private static final String EM_USO = " from tags t where t.user_id = ? and t.deleted_at is null "
            + "and exists (select 1 from transaction_tags tt join transactions x on x.id = tt.transaction_id "
            + "where tt.tag_id = t.id and tt.user_id = t.user_id and x.user_id = t.user_id and x.deleted_at is null)";

    private static final String CRESCENTE = "select t.name" + EM_USO + " order by lower(t.name) asc limit ? offset ?";

    private static final String DECRESCENTE = "select t.name" + EM_USO
            + " order by lower(t.name) desc limit ? offset ?";

    private static final String CONTA = "select count(*)" + EM_USO;

    private final JdbcTemplate jdbc;

    TagSearchJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> find(UUID userId, PedidoDePagina page) {
        String consulta = page.direcao() == PedidoDePagina.Direcao.DESC ? DECRESCENTE : CRESCENTE;
        return jdbc.queryForList(consulta, String.class, userId, page.size(), page.offset());
    }

    @Override
    public long count(UUID userId) {
        return Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, userId));
    }
}
