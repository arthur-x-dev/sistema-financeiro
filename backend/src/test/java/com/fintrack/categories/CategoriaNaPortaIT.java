package com.fintrack.categories;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.FindCategory;
import com.fintrack.testsupport.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0048: a consulta que a M-0049 usará para aceitar ou recusar o {@code categoryId} de um lançamento. */
@IntegrationTest
class CategoriaNaPortaIT {

    @Autowired
    FindCategory categorias;

    @Autowired
    JdbcTemplate jdbc;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID categoria(UUID dono, UUID pai, String nome, boolean excluida) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into categories (id, user_id, parent_id, name, kind, created_at, updated_at, version, "
                + "deleted_at) values (?, ?, ?, ?, 'INCOME', now(), now(), 3, case when ? then now() end)",
                id, dono, pai, nome, excluida);
        return id;
    }

    @Test
    void deve_achar_a_do_sistema_e_a_propria_viva_e_nada_alem() {
        // prova: a porta aplica dono e exclusão · mata: sem filtro de user_id; sem «user_id is null»; sem filtro de
        // deleted_at; system calculado ao contrário; campo trocado no mapeamento
        UUID ana = usuario();
        UUID bia = usuario();
        UUID raiz = categoria(ana, null, "Teste Raiz", false);
        UUID filha = categoria(ana, raiz, "Teste Filha", false);
        UUID excluida = categoria(ana, null, "Teste Excluida", true);
        UUID sistema = jdbc.queryForObject("select id from categories where user_id is null and name = 'Salário'",
                UUID.class);

        assertThat(categorias.find(ana, filha))
                .contains(new Category(filha, "Teste Filha", Category.Kind.INCOME, raiz, false, 3));
        assertThat(categorias.find(ana, sistema))
                .contains(new Category(sistema, "Salário", Category.Kind.INCOME, null, true, 0));
        assertThat(categorias.find(bia, raiz)).isEmpty();
        assertThat(categorias.find(ana, excluida)).isEmpty();
        assertThat(categorias.find(ana, UUID.randomUUID())).isEmpty();
    }
}
