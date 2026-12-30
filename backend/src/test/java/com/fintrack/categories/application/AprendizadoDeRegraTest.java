package com.fintrack.categories.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.categories.application.port.in.LearnCategory;
import com.fintrack.categories.application.port.out.CategoryRuleStore;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

/** M-0052, D10: que regra a correção ensina, e o que se registra dela. */
@Tag("seguranca")
class AprendizadoDeRegraTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CATEGORIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID JA_EXISTENTE = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final Instant AGORA = Instant.parse("2026-03-04T12:00:00Z");
    private static final String IP = "203.0.113.7";

    private final CategoryRuleStore regras = mock(CategoryRuleStore.class);
    private final CategoryStore categorias = mock(CategoryStore.class);
    private final TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
    private final CategoryRuleService servico = new CategoryRuleService(regras, categorias, trilha,
            Clock.fixed(AGORA, ZoneOffset.UTC), TransactionOperations.withoutTransaction());

    private void aprender(String estabelecimento, String descricao) {
        servico.learn(new LearnCategory.Command(ANA, estabelecimento, descricao, CATEGORIA, IP));
    }

    private CategoryRule pedida() {
        ArgumentCaptor<CategoryRule> regra = ArgumentCaptor.forClass(CategoryRule.class);
        verify(regras).learn(eq(ANA), regra.capture(), eq(AGORA));
        return regra.getValue();
    }

    private EventoDeAuditoria auditado() {
        ArgumentCaptor<EventoDeAuditoria> evento = ArgumentCaptor.forClass(EventoDeAuditoria.class);
        verify(trilha).registrar(evento.capture());
        return evento.getValue();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "'  PADARIA   Zé ', Compra, MERCHANT, padaria ze",
        "-, '  Pix   do João ', DESCRIPTION, pix do joao",
        "abc, Compra, MERCHANT, abc",
        "-, abc, DESCRIPTION, abc"})
    void deve_ensinar_o_estabelecimento_ou_sem_ele_a_descricao_inteira(String estabelecimento, String descricao,
            CategoryRule.MatchField campo, String padrao) {
        // prova: D10 · mata: descrição mesmo com estabelecimento; texto cru; CONTAINS ou STARTS_WITH; origem USER;
        // prioridade diferente do padrão; mínimo de 4
        aprender(estabelecimento, descricao);

        CategoryRule regra = pedida();
        assertThat(regra).isEqualTo(new CategoryRule(regra.id(), campo, CategoryRule.MatchType.EQUALS, padrao,
                CATEGORIA, 100, CategoryRule.Source.LEARNED, 0));
        assertThat(regra.id().version()).isEqualTo(7);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "ab, Compra no mercado", "' a  ', Compra no mercado", "-, ab", "-, ' x '", "𝔸𝔹, Compra no mercado"})
    void nao_deve_ensinar_nem_falhar_quando_o_texto_normaliza_para_menos_de_tres(String estabelecimento,
            String descricao) {
        // prova: nada gravado, sem exceção, e sem cair na descrição quando há estabelecimento · mata: exceção de padrão
        // curto (400 na correção); regra curta; descrição como reserva; tamanho em UTF-16 (o par substituto)
        aprender(estabelecimento, descricao);

        verifyNoInteractions(regras, trilha);
    }

    @Test
    void deve_auditar_a_regra_que_nasceu_sem_o_texto() {
        // prova: a trilha da criação · mata: sem trilha; padrão nos detalhes; ação de edição
        when(regras.learn(eq(ANA), any(), eq(AGORA))).thenAnswer(c -> Optional.of(c.getArgument(1)));

        aprender("Padaria Zuleica", "Compra");

        assertThat(auditado()).isEqualTo(new EventoDeAuditoria(ANA, "CATEGORY_RULE_CREATED", "category_rule",
                pedida().id(), IP, null));
    }

    @Test
    void deve_auditar_a_troca_na_regra_que_ja_existia_com_o_id_dela() {
        // prova: a trilha da troca · mata: CREATED na troca; id da regra proposta no lugar do da gravada
        when(regras.learn(eq(ANA), any(), eq(AGORA))).thenReturn(Optional.of(new CategoryRule(JA_EXISTENTE,
                CategoryRule.MatchField.MERCHANT, CategoryRule.MatchType.EQUALS, "padaria", CATEGORIA, 100,
                CategoryRule.Source.LEARNED, 1)));

        aprender("Padaria", "Compra");

        assertThat(auditado()).isEqualTo(new EventoDeAuditoria(ANA, "CATEGORY_RULE_UPDATED", "category_rule",
                JA_EXISTENTE, IP, Map.of("fields", java.util.List.of("categoryId"))));
    }

    @Test
    void nao_deve_auditar_quando_nada_mudou() {
        // prova: regra da pessoa, ou a mesma categoria · mata: trilha de criação ou de edição que não houve
        when(regras.learn(eq(ANA), any(), eq(AGORA))).thenReturn(Optional.empty());

        aprender("Padaria", "Compra");

        verifyNoInteractions(trilha);
    }

    @Test
    void nao_deve_travar_a_categoria_de_novo() {
        // prova: quem chama já a segura com a trava compartilhada · mata: «lock», que na categoria da pessoa é for
        // update: duas correções juntas se travam uma à outra
        aprender("Padaria", "Compra");

        verifyNoInteractions(categorias);
    }
}
