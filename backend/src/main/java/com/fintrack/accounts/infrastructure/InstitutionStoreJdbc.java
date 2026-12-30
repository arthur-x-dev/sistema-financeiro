package com.fintrack.accounts.infrastructure;

import com.fintrack.accounts.application.port.in.Institution;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Dado do sistema, igual para todos: não há dono para filtrar. */
class InstitutionStoreJdbc implements InstitutionStore {

    private static final String LISTA = "select id, name from institutions order by ";
    private static final String FIM = ", id asc limit ? offset ?";
    private static final String CONTA = "select count(*) from institutions";
    private static final String EXISTE = "select exists (select 1 from institutions where id = ?)";

    private final JdbcTemplate jdbc;

    InstitutionStoreJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean exists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(EXISTE, Boolean.class, id));
    }

    @Override
    public Pagina<Institution> list(PedidoDePagina page) {
        String consulta = page.direcao() == PedidoDePagina.Direcao.DESC ? LISTA + "lower(name) desc" + FIM
                : LISTA + "lower(name) asc" + FIM;
        List<Institution> itens = jdbc.query(consulta,
                (rs, linha) -> new Institution(rs.getObject("id", UUID.class), rs.getString("name")),
                page.size(), page.offset());
        return Pagina.de(itens, page, Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class)));
    }
}
