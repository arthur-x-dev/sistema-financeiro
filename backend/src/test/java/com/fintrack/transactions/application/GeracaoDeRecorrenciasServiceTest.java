package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeRecorrencias.ANA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.BIA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.CONTA;
import static com.fintrack.transactions.application.LivroDeRecorrencias.GASTO;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** M-0056: a rodada que cria os lançamentos do dia. */
@ExtendWith(OutputCaptureExtension.class)
class GeracaoDeRecorrenciasServiceTest {

    private final LivroDeRecorrencias livro = new LivroDeRecorrencias();

    private static Clock em(String instante) {
        return Clock.fixed(Instant.parse(instante), ZoneOffset.UTC);
    }

    private int rodada(String instante) {
        return livro.servico(em(instante)).generateDue();
    }

    private LocalDate proxima(Recurrence r) {
        return livro.linhas.get(r.id()).nextDate();
    }

    @Test
    void deve_lancar_no_dia_com_o_que_a_recorrencia_diz_e_avancar_a_proxima() {
        // prova: o que a ocorrência carrega, pela porta do lançamento · mata: campo trocado ou esquecido; sem a
        // ocorrência; próxima parada; lançamento fora da transação da próxima data
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-01-31", null, GASTO);

        assertThat(rodada("2026-01-31T15:00:00Z")).isEqualTo(1);

        CreateTransaction.Command c = livro.lancados.get(0);
        assertThat(c.userId()).isEqualTo(ANA);
        assertThat(c.accountId()).isEqualTo(CONTA);
        assertThat(c.amount()).isEqualTo(Money.of("30.00", "BRL"));
        assertThat(c.direction()).isEqualTo(Direction.DEBIT);
        assertThat(c.description()).isEqualTo("test-descricao-reservada");
        assertThat(c.merchantName()).isEqualTo("test-loja");
        assertThat(c.categoryId()).isEqualTo(GASTO);
        assertThat(c.notes()).isNull();
        assertThat(c.international()).isFalse();
        assertThat(c.tags()).isEmpty();
        assertThat(c.installments()).isNull();
        assertThat(c.ip()).isNull();
        assertThat(c.occurrence().recurrenceId()).isEqualTo(r.id());
        assertThat(c.occurrence().date()).isEqualTo(LocalDate.parse("2026-01-31"));
        // meio-dia em São Paulo
        assertThat(c.bookedAt()).isEqualTo(Instant.parse("2026-01-31T15:00:00Z"));
        assertThat(proxima(r)).isEqualTo(LocalDate.parse("2026-02-28"));
        assertThat(livro.linhas.get(r.id()).version()).isEqualTo(1);
        assertThat(livro.passos).noneMatch(p -> p.startsWith("fora:"));
        assertThat(livro.passos).containsSubsequence("categoria", "linha", "lancamento");
    }

    @Test
    void deve_criar_todas_as_perdidas_cada_uma_com_a_sua_data() {
        // prova: depois de uma parada · mata: só uma por rodada; todas com a data de hoje; parar antes de hoje
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-01-31", null, null);

        assertThat(rodada("2026-04-30T15:00:00Z")).isEqualTo(4);

        assertThat(livro.lancados).extracting(c -> c.occurrence().date().toString())
                .containsExactly("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30");
        assertThat(livro.lancados).extracting(c -> c.bookedAt().toString()).containsExactly("2026-01-31T15:00:00Z",
                "2026-02-28T15:00:00Z", "2026-03-31T15:00:00Z", "2026-04-30T15:00:00Z");
        assertThat(proxima(r)).isEqualTo(LocalDate.parse("2026-05-31"));
        assertThat(rodada("2026-04-30T15:00:00Z")).isZero();
    }

    @Test
    void deve_usar_o_meio_dia_local_dos_dois_lados_do_horario_de_verao() {
        // prova: a hora é a do fuso no dia de cada ocorrência · mata: somar ao instante; deslocamento fixo; UTC
        livro.fusos.put(ANA, "America/New_York");
        livro.semear(ANA, Frequency.MONTHLY, "2026-02-08", null, null);

        rodada("2026-03-08T20:00:00Z");

        assertThat(livro.lancados).extracting(c -> c.bookedAt().toString())
                .containsExactly("2026-02-08T17:00:00Z", "2026-03-08T16:00:00Z");
    }

    @Test
    void deve_decidir_o_dia_no_fuso_de_cada_pessoa() {
        // prova: «no fuso da pessoa» · mata: hoje em UTC; um fuso só para a rodada
        livro.fusos.put(BIA, "Asia/Tokyo");
        livro.semear(ANA, Frequency.WEEKLY, "2026-02-01", null, null);
        livro.semear(BIA, Frequency.WEEKLY, "2026-02-01", null, null);

        // 31/01 às 22h em São Paulo, 01/02 às 10h em Tóquio
        assertThat(rodada("2026-02-01T01:00:00Z")).isEqualTo(1);

        assertThat(livro.lancados).singleElement().extracting(CreateTransaction.Command::userId).isEqualTo(BIA);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pacific/Kiritimati", "Etc/GMT+12"})
    void deve_alcancar_o_dia_nos_fusos_extremos(String fuso) {
        // prova: o corte da lista cobre +14 e -12 · mata: lista cortada no dia UTC
        livro.fusos.put(ANA, fuso);
        LocalDate hoje = LocalDate.ofInstant(Instant.parse("2026-02-01T11:00:00Z"), java.time.ZoneId.of(fuso));
        livro.semear(ANA, Frequency.WEEKLY, hoje.toString(), null, null);

        assertThat(rodada("2026-02-01T11:00:00Z")).isEqualTo(1);
    }

    @Test
    void deve_parar_no_fim_que_e_inclusivo() {
        // prova: a ocorrência do dia do fim é criada, e nenhuma depois · mata: fim exclusivo; fim ignorado; fim olhado
        // só na lista (a rodada passaria dele)
        Recurrence r = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", "2026-01-19", null);

        assertThat(rodada("2026-03-01T15:00:00Z")).isEqualTo(3);

        assertThat(livro.lancados).extracting(c -> c.occurrence().date().toString())
                .containsExactly("2026-01-05", "2026-01-12", "2026-01-19");
        assertThat(proxima(r)).isEqualTo(LocalDate.parse("2026-01-26"));
        assertThat(rodada("2026-04-01T15:00:00Z")).isZero();
    }

    @Test
    void deve_limitar_as_ocorrencias_de_uma_recorrencia_por_rodada() {
        // prova: teto de 60, e o resto na rodada seguinte · mata: sem teto; teto por rodada inteira (a segunda ficaria
        // sem nada); próxima que se perde no corte
        livro.semear(ANA, Frequency.WEEKLY, "2025-01-06", null, null);
        livro.semear(ANA, Frequency.WEEKLY, "2025-01-06", null, null);
        // 2025-01-06 a 2026-03-30: 65 semanas
        assertThat(rodada("2026-03-30T15:00:00Z")).isEqualTo(120);
        assertThat(rodada("2026-03-30T15:00:00Z")).isEqualTo(10);
        assertThat(livro.lancados).extracting(c -> c.occurrence().recurrenceId() + " " + c.occurrence().date())
                .doesNotHaveDuplicates().hasSize(130);
    }

    @Test
    void deve_percorrer_a_lista_em_lotes_ate_o_fim() {
        // prova: lote de 100 com posição · mata: um lote só; posição parada (laço sem fim); sem limite
        for (int i = 0; i < 101; i++) {
            livro.semear(ANA, Frequency.MONTHLY, "2026-01-10", null, null);
        }

        assertThat(rodada("2026-01-10T15:00:00Z")).isEqualTo(101);
        assertThat(livro.limites).containsExactly(100, 100);
    }

    @Test
    void deve_pular_quem_nao_esta_ativo_e_recuperar_quando_voltar() {
        // prova: usuário em exclusão ou bloqueado · mata: lançar mesmo assim; avançar a próxima sem lançar
        Recurrence r = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, null);
        livro.inativos.add(ANA);
        assertThat(rodada("2026-01-12T15:00:00Z")).isZero();
        assertThat(proxima(r)).isEqualTo(LocalDate.parse("2026-01-05"));

        livro.inativos.clear();
        assertThat(rodada("2026-01-12T15:00:00Z")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deve_seguir_depois_de_um_item_que_falha_e_tentar_de_novo(boolean erro, CapturedOutput saida) {
        // prova: RuntimeException ou Error desfaz só a ocorrência, e nada se perde · mata: capturar só
        // RuntimeException; próxima avançada fora da transação; falha que para a rodada; pular a que falhou; log com a
        // mensagem, o valor ou o texto
        Recurrence ruim = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, null);
        Recurrence boa = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, null);
        livro.aoLancar = c -> {
            if (c.occurrence().recurrenceId().equals(ruim.id())
                    && c.occurrence().date().equals(LocalDate.parse("2026-01-12"))) {
                if (erro) {
                    throw new StackOverflowError("test-mensagem-do-banco 30.00");
                }
                throw new ConflitoException();
            }
        };

        assertThat(rodada("2026-01-19T15:00:00Z")).isEqualTo(4);

        assertThat(proxima(ruim)).isEqualTo(LocalDate.parse("2026-01-12"));
        assertThat(proxima(boa)).isEqualTo(LocalDate.parse("2026-01-26"));
        assertThat(saida.getAll()).contains("WARN", ruim.id().toString())
                .doesNotContain("test-mensagem-do-banco", "test-descricao-reservada", "test-loja", "30.00");

        livro.aoLancar = c -> { };
        assertThat(rodada("2026-01-19T15:00:00Z")).isEqualTo(2);
        assertThat(livro.lancados).extracting(c -> c.occurrence().recurrenceId() + " " + c.occurrence().date())
                .doesNotHaveDuplicates().hasSize(6);
    }

    @Test
    void nao_deve_lancar_quando_a_linha_mudou_depois_da_leitura() {
        // prova: quem perde a disputa (outro job, PATCH, DELETE) não cria nada · mata: lançar sem olhar o que o avanço
        // devolveu; avanço sem a versão
        Recurrence r = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, GASTO);
        UUID id = r.id();
        livro.antesDeAvancar = () -> livro.linhas.put(id,
                LivroDeRecorrencias.com(r, r.nextDate(), GASTO, 8));
        var servico = livro.servico(em("2026-01-05T15:00:00Z"));

        assertThat(servico.generateDue()).isZero();

        assertThat(livro.lancados).isEmpty();
        assertThat(proxima(r)).isEqualTo(LocalDate.parse("2026-01-05"));
    }

    @Test
    void deve_devolver_zero_sem_nada_vencido() {
        // prova: nada antes da hora · mata: lançar a de amanhã
        livro.semear(ANA, Frequency.MONTHLY, "2026-02-01", null, null);

        assertThat(rodada("2026-01-31T15:00:00Z")).isZero();
        assertThat(livro.lancados).isEmpty();
        assertThat(livro.auditados).isEmpty();
    }

    @Test
    void nao_deve_por_texto_nem_valor_no_toString() {
        // prova: ficha, log · mata: toString do record
        Recurrence r = livro.semear(ANA, Frequency.MONTHLY, "2026-02-01", null, null);

        assertThat(r.toString()).doesNotContain("test-descricao-reservada", "test-loja", "30.00");
        assertThat(List.of(r).toString()).contains(r.id().toString());
    }

    @Test
    void deve_pular_sem_aviso_a_excluida_depois_de_listada(CapturedOutput saida) {
        // prova: excluída no meio da rodada não lança nem é falha · mata: usar a linha sem ver se ainda existe
        Recurrence uma = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, null);
        Recurrence outra = livro.semear(ANA, Frequency.WEEKLY, "2026-01-05", null, null);
        livro.aoLancar = c -> livro.linhas.remove(
                c.occurrence().recurrenceId().equals(uma.id()) ? outra.id() : uma.id());

        assertThat(rodada("2026-01-05T15:00:00Z")).isEqualTo(1);

        assertThat(saida.getAll()).doesNotContain(uma.id().toString(), outra.id().toString());
    }
}
