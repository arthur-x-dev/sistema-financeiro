package com.fintrack.categories;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.testsupport.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0051: o motor que a M-0052 chamará, com o banco de verdade. */
@IntegrationTest
class CategorizadorNaPortaIT {

    @Autowired
    Categorizer motor;

    @Autowired
    CreateCategoryRule criacao;

    @Autowired
    DeleteCategoryRule exclusao;

    @Autowired
    CreateCategory novaCategoria;

    @Autowired
    DeleteCategory excluiCategoria;

    @Autowired
    JdbcTemplate jdbc;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID categoria(UUID dono) {
        return novaCategoria.create(new CreateCategory.Command(dono, "test-" + UUID.randomUUID(),
                Category.Kind.EXPENSE, null, "203.0.113.7")).id();
    }

    private CategoryRule regra(UUID dono, String padrao, UUID categoria) {
        return criacao.create(new CreateCategoryRule.Command(dono, CategoryRule.MatchField.DESCRIPTION,
                CategoryRule.MatchType.CONTAINS, padrao, categoria, 100, "203.0.113.7"));
    }

    private java.util.Optional<UUID> categoriaDe(UUID dono, String descricao) {
        return motor.categorize(new Categorizer.Text(dono, null, descricao)).map(Categorizer.Match::categoryId);
    }

    @Test
    void deve_aplicar_so_as_regras_vivas_do_dono() {
        // prova: dono e exclusão no SQL · mata: regras sem filtro de user_id; sem filtro de deleted_at; categoria
        // excluída que deixa a regra viva; exclusão da categoria levando a regra de outra
        UUID ana = usuario();
        UUID bia = usuario();
        UUID some = categoria(ana);
        UUID fica = categoria(ana);
        regra(ana, "Padaria Azul", some);
        CategoryRule outra = regra(ana, "mercado azul", fica);

        assertThat(categoriaDe(ana, "PADARIA AZUL 01")).contains(some);
        assertThat(categoriaDe(bia, "PADARIA AZUL 01")).isEmpty();

        excluiCategoria.delete(new DeleteCategory.Command(ana, some, "203.0.113.7"));

        assertThat(categoriaDe(ana, "PADARIA AZUL 01")).isEmpty();
        assertThat(categoriaDe(ana, "Mercado Azul")).contains(fica);

        exclusao.delete(new DeleteCategoryRule.Command(ana, outra.id(), "203.0.113.7"));

        assertThat(categoriaDe(ana, "Mercado Azul")).isEmpty();
    }

    @Test
    void deve_guardar_e_comparar_coringa_como_texto() {
        // prova: %, _ e \ atravessam o banco como são · mata: escape a mais na gravação; comparação por «like» no SQL
        UUID ana = usuario();
        UUID c = categoria(ana);
        CategoryRule r = regra(ana, "50%_A\\B", c);

        assertThat(jdbc.queryForObject("select pattern from category_rules where id = ?", String.class, r.id()))
                .isEqualTo("50%_a\\b");
        assertThat(categoriaDe(ana, "cupom 50%_a\\b fim")).contains(c);
        assertThat(categoriaDe(ana, "cupom 500xa\\b")).isEmpty();
    }
}
