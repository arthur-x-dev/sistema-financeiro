package com.fintrack.categories;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.CreateCategory;
import com.fintrack.categories.application.port.in.CreateCategoryRule;
import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.DeleteCategory;
import com.fintrack.categories.application.port.in.DeleteCategoryRule;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.testsupport.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0051 e M-0052: o motor e o aprendizado que o lançamento chama, com o banco de verdade. */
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
    LearnCategory aprendizado;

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
        return motor.categorize(new Categorizer.Text(dono, null, descricao), Category.Kind.EXPENSE)
                .map(Categorizer.Match::categoryId);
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

    private void aprender(UUID dono, String estabelecimento, UUID categoria) {
        aprendizado.learn(new LearnCategory.Command(dono, estabelecimento, "Teste Compra", categoria, "203.0.113.7"));
    }

    private List<Map<String, Object>> regrasDe(UUID dono) {
        return jdbc.queryForList("select id, source, match_field, match_type, pattern, category_id, priority, "
                + "hit_count, version, deleted_at is null as viva from category_rules where user_id = ? order by id",
                dono);
    }

    @Test
    void deve_pular_no_banco_a_regra_cuja_categoria_nao_serve_a_direcao() {
        // prova: o tipo vem da categoria gravada · mata: tipo não lido; categoria do sistema não encontrada
        UUID ana = usuario();
        UUID gasto = categoria(ana);
        UUID salario = UUID.fromString("01940000-0000-7000-8000-000000000013");
        criacao.create(new CreateCategoryRule.Command(ana, CategoryRule.MatchField.DESCRIPTION,
                CategoryRule.MatchType.CONTAINS, "firma", salario, 0, "203.0.113.7"));
        regra(ana, "firma azul", gasto);
        Categorizer.Text texto = new Categorizer.Text(ana, null, "Firma Azul");

        assertThat(motor.categorize(texto, Category.Kind.EXPENSE)).map(Categorizer.Match::categoryId).contains(gasto);
        assertThat(motor.categorize(texto, Category.Kind.INCOME)).map(Categorizer.Match::categoryId).contains(salario);
    }

    @Test
    void deve_trocar_a_categoria_da_regra_aprendida_em_vez_de_repetir() {
        // prova: uma regra por condição, trocada no próprio comando · mata: insert simples (409); «do nothing»; regra
        // nova a cada correção; versão que não sobe na troca ou que sobe sem troca
        UUID ana = usuario();
        UUID primeira = categoria(ana);
        UUID segunda = categoria(ana);

        aprender(ana, "Padaria  Azul", primeira);
        Map<String, Object> nascida = regrasDe(ana).getFirst();
        assertThat(nascida).containsEntry("source", "LEARNED").containsEntry("match_field", "MERCHANT")
                .containsEntry("match_type", "EQUALS").containsEntry("pattern", "padaria azul")
                .containsEntry("category_id", primeira).containsEntry("priority", 100)
                .containsEntry("hit_count", 0).containsEntry("version", 0L);

        aprender(ana, "PADARIA AZUL", segunda);
        aprender(ana, "padaria azul", segunda);

        assertThat(regrasDe(ana)).singleElement().satisfies(r -> assertThat(r)
                .containsEntry("id", nascida.get("id")).containsEntry("category_id", segunda)
                .containsEntry("version", 1L));
        assertThat(jdbc.queryForList("select action from audit_log where entity_type = 'category_rule' "
                + "and entity_id = ? order by id", String.class, nascida.get("id")))
                .containsExactly("CATEGORY_RULE_CREATED", "CATEGORY_RULE_UPDATED");
    }

    @Test
    void nao_deve_alterar_a_regra_que_a_pessoa_escreveu_com_a_mesma_condicao() {
        // prova: G1 da M-0051, a chave ignora a origem · mata: «do update» sem olhar a origem; regra aprendida ao lado
        UUID ana = usuario();
        UUID dela = categoria(ana);
        UUID outra = categoria(ana);
        criacao.create(new CreateCategoryRule.Command(ana, CategoryRule.MatchField.MERCHANT,
                CategoryRule.MatchType.EQUALS, "padaria azul", dela, 7, "203.0.113.7"));
        List<Map<String, Object>> antes = regrasDe(ana);

        aprender(ana, "Padaria Azul", outra);

        assertThat(regrasDe(ana)).isEqualTo(antes);
    }

    @Test
    void deve_aprender_de_novo_depois_de_a_pessoa_excluir_a_regra() {
        // prova: a excluída não bloqueia nem é reanimada · mata: «on conflict» sobre chave que inclui as excluídas;
        // update que ressuscita a linha excluída
        UUID ana = usuario();
        UUID c = categoria(ana);
        aprender(ana, "Padaria Azul", c);
        UUID antiga = (UUID) regrasDe(ana).getFirst().get("id");
        exclusao.delete(new DeleteCategoryRule.Command(ana, antiga, "203.0.113.7"));

        aprender(ana, "Padaria Azul", c);

        assertThat(regrasDe(ana)).extracting(r -> r.get("viva")).containsExactly(false, true);
    }
}
