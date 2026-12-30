package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeRecorrencias.ANA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.BIA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.CONTA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.EM_DOLAR;
import static com.fintrack.transactions.application.LivroDeRecorrencias.GASTO;
import static com.fintrack.transactions.application.LivroDeRecorrencias.OUTRA_CONTA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.RECEITA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0056: cadastrar, editar e excluir a recorrência. Hoje é 2026-01-15 em São Paulo. */
class RecorrenciaServiceTest {

    private final LivroDeRecorrencias livro = new LivroDeRecorrencias();
    private final RecurrenceService servico = livro.servico(em("2026-01-15T12:00:00Z"));

    private static Clock em(String instante) {
        return Clock.fixed(Instant.parse(instante), ZoneOffset.UTC);
    }

    private static LocalDate dia(String texto) {
        return texto == null ? null : LocalDate.parse(texto);
    }

    private static CreateRecurrence.Command nova(UUID conta, Money valor, Direction sentido, UUID categoria,
            String primeira, String fim) {
        return new CreateRecurrence.Command(ANA, conta, valor, sentido, "test-descricao-reservada", "test-loja",
                categoria, Frequency.MONTHLY, dia(primeira), dia(fim), "127.0.0.1");
    }

    private static CreateRecurrence.Command em(String primeira, String fim) {
        return nova(CONTA, Money.of("30.00", "BRL"), Direction.DEBIT, null, primeira, fim);
    }

    private static UpdateRecurrence.Command mudanca(Recurrence r, long versao, UUID conta, Money valor,
            Direction sentido, UUID categoria, Frequency frequencia, String fim, Set<String> limpos) {
        return new UpdateRecurrence.Command(ANA, r.id(), versao, conta, valor, sentido, null, null, categoria,
                frequencia, dia(fim), limpos, "127.0.0.1");
    }

    private static void recusa(Runnable acao, String campo) {
        assertThatThrownBy(acao::run).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo(campo));
    }

    @Test
    void deve_gravar_a_primeira_data_como_proxima_sem_lancar_nada() {
        // prova: o POST só cadastra; quem lança é o job, mesmo para hoje · mata: lançar na criação; próxima adiantada
        Recurrence r = servico.create(em("2026-01-15", "2026-01-15"));

        assertThat(r.nextDate()).isEqualTo(dia("2026-01-15"));
        assertThat(r.endDate()).isEqualTo(dia("2026-01-15"));
        assertThat(r.version()).isZero();
        assertThat(r.schedule().frequency()).isEqualTo(Frequency.MONTHLY);
        assertThat(livro.lancados).isEmpty();
        assertThat(livro.linhas).containsOnlyKeys(r.id());
    }

    @Test
    void deve_travar_a_conta_sem_mover_saldo_e_registrar_sem_valor_nem_texto() {
        // prova: não nasce em conta que está sendo excluída; trilha · mata: sem a trava; mover o valor; valor ou texto
        // nos detalhes; fora da transação
        servico.create(em("2026-02-01", null));

        assertThat(livro.passos).containsSubsequence("linha", "conta:" + CONTA + ":0", "trilha")
                .noneMatch(p -> p.startsWith("fora:"));
        assertThat(livro.auditados).singleElement().satisfies(e -> {
            assertThat(e.toString()).contains("RECURRENCE_CREATED");
            assertThat(e.toString()).doesNotContain("test-descricao-reservada", "test-loja", "30.00");
        });
    }

    @Test
    void deve_recusar_a_conta_que_sumiu_na_hora_da_trava() {
        // prova: a corrida com a exclusão da conta é 400 e não deixa resto · mata: ignorar o que a trava devolveu
        livro.contaSumida = CONTA;

        recusa(() -> servico.create(em("2026-02-01", null)), "accountId");
        assertThat(livro.linhas).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "2026-01-14|-|startDate", "2031-01-16|-|startDate", "2026-02-01|2026-01-31|endDate"})
    void deve_recusar_datas_fora_do_intervalo(String primeira, String fim, String campo) {
        // prova: de hoje a 5 anos; fim não antes da primeira · mata: aceitar o passado; sem teto; fim sem conferir
        recusa(() -> servico.create(em(primeira, fim)), campo);
        assertThat(livro.linhas).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "2026-01-15|-", "2031-01-15|-", "2026-02-01|2026-02-01", "2026-02-01|9999-12-31"})
    void deve_aceitar_as_bordas(String primeira, String fim) {
        // prova: hoje, o teto e o ano extremo · mata: borda exclusiva; fim com o teto da primeira data
        assertThat(servico.create(em(primeira, fim)).endDate()).isEqualTo(dia(fim));
    }

    @ParameterizedTest
    @CsvSource({"2026-01-16T09:00:00Z,2026-01-15", "2026-01-15T09:00:00Z,2026-01-14"})
    void deve_contar_hoje_no_fuso_da_pessoa(String agora, String hoje) {
        // prova: às 09h UTC, em Honolulu ainda é a véspera · mata: hoje em UTC ou em São Paulo
        livro.fusos.put(ANA, "Pacific/Honolulu");
        RecurrenceService outro = livro.servico(em(agora));

        assertThat(outro.create(em(hoje, null)).nextDate()).isEqualTo(dia(hoje));
    }

    @Test
    void deve_recusar_conta_moeda_categoria_e_valor_no_campo_de_cada_um() {
        // prova: as recusas do lançamento · mata: aceitar; campo trocado; categoria sem conferir o sentido
        recusa(() -> servico.create(nova(UUID.randomUUID(), Money.of("1.00", "BRL"), Direction.DEBIT, null,
                "2026-02-01", null)), "accountId");
        recusa(() -> servico.create(nova(EM_DOLAR, Money.of("1.00", "BRL"), Direction.DEBIT, null, "2026-02-01",
                null)), "amount");
        recusa(() -> servico.create(nova(CONTA, Money.of("0.00", "BRL"), Direction.DEBIT, null, "2026-02-01", null)),
                "amount");
        recusa(() -> servico.create(nova(CONTA, Money.of("1.00", "BRL"), Direction.DEBIT, UUID.randomUUID(),
                "2026-02-01", null)), "categoryId");
        recusa(() -> servico.create(nova(CONTA, Money.of("1.00", "BRL"), Direction.DEBIT, RECEITA, "2026-02-01",
                null)), "categoryId");
        assertThat(livro.linhas).isEmpty();
    }

    @Test
    void deve_mudar_valor_e_conta_sem_mexer_na_proxima_data() {
        // prova: editar não muda a próxima nem o já lançado · mata: reancorar em toda edição (31 vira 28); lançar
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-01-31", null, GASTO);
        livro.linhas.put(r.id(), LivroDeRecorrencias.com(r, dia("2026-02-28"), GASTO, 0));

        Recurrence gravada = servico.update(mudanca(r, 0, OUTRA_CONTA, Money.of("45.00", "BRL"), null, null,
                Frequency.MONTHLY, null, Set.of()));

        assertThat(gravada.accountId()).isEqualTo(OUTRA_CONTA);
        assertThat(gravada.amount()).isEqualTo(Money.of("45.00", "BRL"));
        assertThat(gravada.nextDate()).isEqualTo(dia("2026-02-28"));
        assertThat(gravada.schedule().after(dia("2026-02-28"))).isEqualTo(dia("2026-03-31"));
        assertThat(gravada.version()).isEqualTo(1);
        assertThat(gravada.description()).isEqualTo("test-descricao-reservada");
        assertThat(livro.passos).containsSubsequence("linha", "conta:" + OUTRA_CONTA + ":0");
        assertThat(livro.lancados).isEmpty();
    }

    @Test
    void deve_reancorar_na_proxima_data_quando_a_frequencia_muda() {
        // prova: a nova frequência conta a partir da próxima, que não muda · mata: manter a âncora antiga; recalcular a
        // próxima ao trocar
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", null, null);

        Recurrence gravada = servico.update(mudanca(r, 0, null, null, null, null, Frequency.WEEKLY, null, Set.of()));

        assertThat(gravada.nextDate()).isEqualTo(dia("2026-02-10"));
        assertThat(gravada.schedule().after(dia("2026-02-10"))).isEqualTo(dia("2026-02-17"));
    }

    @Test
    void deve_limpar_o_fim_e_a_categoria_e_recusar_fim_antes_de_hoje() {
        // prova: null limpa; o fim na edição é de hoje em diante · mata: null ignorado; fim no passado aceito
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", "2026-12-10", GASTO);

        Recurrence sem = servico.update(mudanca(r, 0, null, null, null, null, null, null,
                Set.of("endDate", "categoryId")));
        assertThat(sem.endDate()).isNull();
        assertThat(sem.categoryId()).isNull();

        recusa(() -> servico.update(mudanca(r, 1, null, null, null, null, null, "2026-01-14", Set.of())), "endDate");
        assertThat(servico.update(mudanca(r, 1, null, null, null, null, null, "2026-01-15", Set.of())).endDate())
                .isEqualTo(dia("2026-01-15"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-31", "-"})
    void deve_retomar_de_hoje_a_recorrencia_encerrada_que_volta_a_valer(String fim) {
        // prova: estender o fim não cria o que ficou entre o fim antigo e hoje · mata: manter a próxima no passado;
        // avançar a partir de hoje fora da sequência
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2025-10-31", "2025-10-31", null);
        livro.linhas.put(r.id(), LivroDeRecorrencias.com(r, dia("2025-11-30"), null, 0));
        boolean limpa = fim.equals("-");

        Recurrence gravada = servico.update(mudanca(r, 0, null, null, null, null, null, limpa ? null : fim,
                limpa ? Set.of("endDate") : Set.of()));

        assertThat(gravada.nextDate()).isEqualTo(dia("2026-01-31"));
    }

    @Test
    void nao_deve_pular_o_atrasado_de_quem_nao_estava_encerrado() {
        // prova: próxima no passado por parada do job fica · mata: toda edição do fim avança até hoje
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2025-11-10", null, null);

        assertThat(servico.update(mudanca(r, 0, null, null, null, null, null, "2026-12-31", Set.of())).nextDate())
                .isEqualTo(dia("2025-11-10"));
    }

    @Test
    void deve_recusar_na_edicao_o_que_recusa_na_criacao() {
        // prova: conta, moeda, categoria e sentido · mata: edição sem as conferências; 400 com a linha já gravada
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", null, GASTO);

        recusa(() -> servico.update(mudanca(r, 0, UUID.randomUUID(), null, null, null, null, null, Set.of())),
                "accountId");
        recusa(() -> servico.update(mudanca(r, 0, EM_DOLAR, null, null, null, null, null, Set.of())), "accountId");
        recusa(() -> servico.update(mudanca(r, 0, null, Money.of("1.00", "USD"), null, null, null, null, Set.of())),
                "amount");
        recusa(() -> servico.update(mudanca(r, 0, null, Money.of("-1.00", "BRL"), null, null, null, null, Set.of())),
                "amount");
        recusa(() -> servico.update(mudanca(r, 0, null, null, Direction.CREDIT, null, null, null, Set.of())),
                "direction");
        recusa(() -> servico.update(mudanca(r, 0, null, null, null, RECEITA, null, null, Set.of())), "categoryId");
        assertThat(livro.linhas.get(r.id())).isEqualTo(r);
    }

    @Test
    void deve_responder_404_ao_que_nao_e_da_pessoa_e_409_a_versao_velha() {
        // prova: isolamento e versão, nesta ordem · mata: 409 ou 400 para a de outra pessoa; versão sem conferir
        Recurrence alheia = livro.semear(BIA, Frequency.MONTHLY, "2026-02-10", null, null);
        Recurrence minha = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", null, null);

        assertThatThrownBy(() -> servico.update(mudanca(alheia, 9, EM_DOLAR, null, null, null, null, null, Set.of())))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThatThrownBy(() -> servico.update(mudanca(minha, 9, EM_DOLAR, null, null, null, null, null, Set.of())))
                .isInstanceOf(ConflitoException.class);
        assertThatThrownBy(() -> servico.delete(ANA, alheia.id(), "127.0.0.1"))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThat(livro.linhas).containsOnlyKeys(alheia.id(), minha.id());
    }

    @Test
    void deve_excluir_uma_vez_e_registrar() {
        // prova: excluir encerra; a segunda vez é 404 · mata: exclusão que não grava; 204 repetido
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", null, null);

        servico.delete(ANA, r.id(), "127.0.0.1");

        assertThat(livro.linhas).isEmpty();
        assertThat(livro.auditados).singleElement()
                .satisfies(e -> assertThat(e.toString()).contains("RECURRENCE_DELETED"));
        assertThatThrownBy(() -> servico.delete(ANA, r.id(), "127.0.0.1"))
                .isInstanceOf(RecursoNaoEncontradoException.class);
    }

    @Test
    void nao_deve_mexer_na_proxima_data_da_encerrada_que_continua_encerrada() {
        // prova: só a que volta a valer avança · mata: retomada em qualquer edição da encerrada
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2025-10-31", "2025-10-31", null);
        livro.linhas.put(r.id(), LivroDeRecorrencias.com(r, dia("2025-11-30"), null, 0));

        Recurrence gravada = servico.update(mudanca(r, 0, null, Money.of("45.00", "BRL"), null, null, null, null,
                Set.of()));

        assertThat(gravada.nextDate()).isEqualTo(dia("2025-11-30"));
    }

    @Test
    void deve_distinguir_a_categoria_pedida_que_nao_existe_da_que_sumiu_no_meio() {
        // prova: a pedida é 400 no campo; a que a linha já tinha e sumiu é 409 · mata: gravar sem a categoria travada;
        // 400 em categoryId a quem só mudou o sentido
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-10", null, UUID.randomUUID());

        recusa(() -> servico.update(mudanca(r, 0, null, null, null, UUID.randomUUID(), null, null, Set.of())),
                "categoryId");
        assertThatThrownBy(() -> servico.update(mudanca(r, 0, null, null, Direction.CREDIT, null, null, null,
                Set.of()))).isInstanceOf(ConflitoException.class);
        assertThat(livro.linhas.get(r.id())).isEqualTo(r);
    }
}
