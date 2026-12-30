package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ABERTURA;
import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.EM_DOLAR;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static com.fintrack.transactions.application.LivroDeTeste.RECEITA;
import static com.fintrack.transactions.application.LivroDeTeste.TRANSFERENCIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.util.List;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** M-0049: as regras do lançamento que não moram no SQL, com as portas em memória ({@link LivroDeTeste}). */
@Tag("seguranca")
class TransacaoServiceTest {

    /** 2026-03-03 23:00 em São Paulo. */
    private static final Instant AGORA = Instant.parse("2026-03-04T02:00:00Z");
    private static final Instant ONTEM = Instant.parse("2026-03-02T15:00:00Z");
    private static final String IP = "203.0.113.7";

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private static Money brl(String valor) {
        return valor == null ? null : Money.of(valor, "BRL");
    }

    private static CreateTransaction.Command lancamento(UUID conta, Money valor, Direction direcao, Instant quando,
            UUID categoria) {
        return new CreateTransaction.Command(ANA, conta, valor, direcao, quando, "Teste Compra", "Teste Loja",
                categoria, "test-nota-reservada", false, List.of(), IP);
    }

    private Transaction lancado(UUID conta, String valor, Direction direcao, UUID categoria) {
        return servico.create(lancamento(conta, brl(valor), direcao, ONTEM, categoria));
    }

    private static UpdateTransaction.Command edicao(Transaction t, UUID conta, String valor, Direction direcao,
            Instant quando, UUID categoria, Set<String> limpos) {
        return new UpdateTransaction.Command(ANA, t.id(), t.version(), conta, brl(valor), direcao, quando, null, null,
                categoria, null, null, limpos, null, IP);
    }

    private static void recusaNoCampo(Runnable acao, String campo) {
        assertThatThrownBy(acao::run).isInstanceOfSatisfying(CampoInvalidoException.class,
                e -> assertThat(e.campo()).isEqualTo(campo));
    }

    private void nadaGravado() {
        assertThat(livro.linhas).isEmpty();
        assertThat(livro.saldos.values()).containsOnly(ABERTURA);
        assertThat(livro.auditados).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"CREDIT, 130.00", "DEBIT, 70.00"})
    void deve_lancar_efetivada_e_manual_somando_o_credito_e_subtraindo_o_debito(Direction direcao, String saldo) {
        // prova: D7 e o que nasce fixo · mata: sinal trocado; status, origin ou categorySource de outro valor; versão 1;
        // saldo ou linha gravados fora da transação
        Transaction criada = lancado(MENOR, "30.00", direcao, null);

        assertThat(criada).isEqualTo(new Transaction(criada.id(), MENOR, brl("30.00"), direcao,
                Transaction.Status.POSTED, ONTEM, "Teste Compra", "Teste Loja", null, Transaction.CategorySource.NONE,
                Transaction.Origin.MANUAL, "test-nota-reservada", false, AGORA, 0, List.of(), null));
        assertThat(livro.linhas).containsOnly(java.util.Map.entry(criada.id(), criada));
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(saldo);
        assertThat(livro.passos).containsSubsequence("linha", "saldo:" + MENOR)
                .noneMatch(p -> p.startsWith("fora:") && !p.equals("fora:trilha"));
    }

    @Test
    void deve_marcar_a_categoria_como_escolhida_pela_pessoa() {
        // prova: categorySource · mata: NONE com categoria; categoria descartada
        Transaction criada = lancado(MENOR, "1.00", Direction.DEBIT, GASTO);

        assertThat(criada.categoryId()).isEqualTo(GASTO);
        assertThat(criada.categorySource()).isEqualTo(Transaction.CategorySource.USER);
    }

    @Test
    void deve_auditar_as_tres_escritas_sem_valor_nem_texto() {
        // prova: a trilha · mata: ação ou entidade trocadas; valor, descrição ou nota nos detalhes; IP perdido
        Transaction criada = lancado(MENOR, "12.34", Direction.DEBIT, null);
        servico.update(edicao(criada, null, "56.78", null, null, null, Set.of("notes")));
        servico.delete(ANA, criada.id(), IP);

        assertThat(livro.auditados).extracting(e -> e.acao())
                .containsExactly("TRANSACTION_CREATED", "TRANSACTION_UPDATED", "TRANSACTION_DELETED");
        assertThat(livro.auditados).allSatisfy(e -> {
            assertThat(e.ator()).isEqualTo(ANA);
            assertThat(e.tipoDaEntidade()).isEqualTo("transaction");
            assertThat(e.idDaEntidade()).isEqualTo(criada.id());
            assertThat(e.ip()).isEqualTo(IP);
            assertThat(String.valueOf(e.detalhes())).doesNotContain("12.34", "56.78", "Teste", "test-nota");
        });
        assertThat(livro.auditados.get(1).detalhes().get("fields").toString()).contains("amount", "notes");
    }

    @Test
    void deve_manter_os_textos_e_o_valor_fora_do_to_string() {
        // prova: nada da pessoa em log · mata: o toString() gerado do record
        Transaction criada = lancado(MENOR, "12.34", Direction.DEBIT, null);
        String textos = criada.toString() + lancamento(MENOR, brl("12.34"), Direction.DEBIT, ONTEM, null)
                + new UpdateTransaction.Command(ANA, criada.id(), 0, null, brl("12.34"), null, null, "Teste Compra",
                        "Teste Loja", null, "test-nota-reservada", null, Set.of(), null, IP);

        assertThat(textos).doesNotContain("Teste Compra", "Teste Loja", "test-nota-reservada", "12.34");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "-, 1.00, accountId", "0198a1b2-c3d4-7e5f-8a9b-0000000000ff, 1.00, accountId",
        "0198a1b2-c3d4-7e5f-8a9b-0000000000a1, 0.00, amount", "0198a1b2-c3d4-7e5f-8a9b-0000000000a1, -1.00, amount",
        "0198a1b2-c3d4-7e5f-8a9b-0000000000a3, 1.00, amount"})
    void deve_recusar_a_conta_que_nao_se_ve_o_valor_que_nao_e_positivo_e_a_outra_moeda(UUID conta, String valor,
            String campo) {
        // prova: id no corpo é 400 no campo; D4 · mata: 404 para a conta do corpo; `< 0` no lugar de `<= 0`; moeda não
        // conferida (BRL em conta em dólar)
        recusaNoCampo(() -> lancado(conta, valor, Direction.DEBIT, null), campo);

        nadaGravado();
    }

    @Test
    void deve_recusar_a_conta_excluida_entre_a_leitura_e_o_saldo_de_dentro_da_transacao() {
        // prova: regra 1 da 4.5, zero linhas no saldo é recusa que desfaz · mata: ignorar o retorno do movimento
        livro.contaSumida = MENOR;

        recusaNoCampo(() -> lancado(MENOR, "1.00", Direction.DEBIT, null), "accountId");

        assertThat(livro.passos).contains("saldo:" + MENOR).doesNotContain("fora:saldo:" + MENOR);
        assertThat(livro.auditados).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2026-03-04T02:59:59Z, true", "America/Sao_Paulo, 2026-03-04T03:00:00Z, false",
        "Asia/Tokyo, 2026-03-04T14:59:59Z, true", "Asia/Tokyo, 2026-03-04T15:00:00Z, false",
        "Pacific/Honolulu, 2026-03-04T02:00:00Z, true", "Pacific/Honolulu, 2026-03-04T10:00:00Z, false",
        "Pacific/Kiritimati, 2026-03-04T09:59:59Z, true", "Pacific/Kiritimati, 2026-03-04T10:00:00Z, false",
        "Pacific/Pago_Pago, 2026-03-04T10:59:59Z, true", "Pacific/Pago_Pago, 2026-03-04T11:00:00Z, false",
        "America/Sao_Paulo, 1900-01-01T12:00:00Z, true", "America/Sao_Paulo, 1899-12-30T12:00:00Z, false",
        // M-0049, confronto: anos que o JSON aceita e o dia local não representa (hoje 500) · mata: converter para o
        // dia antes de recusar o que está fora do intervalo
        "Asia/Tokyo, +1000000000-12-31T23:59:59Z, false", "America/Sao_Paulo, -1000000000-01-01T00:00:00Z, false"})
    void deve_aceitar_ate_o_fim_de_hoje_no_fuso_da_pessoa_e_recusar_o_dia_seguinte(String fuso, Instant quando,
            boolean aceita) {
        // prova: «bookedAt futuro é 400», por dia no fuso do perfil (D5, G1) · mata: comparar instantes; dia em UTC;
        // fuso fixo de São Paulo; sem piso (ano que o banco não guarda)
        livro.fuso = fuso;

        if (aceita) {
            assertThat(servico.create(lancamento(MENOR, brl("1.00"), Direction.DEBIT, quando, null)).status())
                    .isEqualTo(Transaction.Status.POSTED);
        } else {
            recusaNoCampo(() -> servico.create(lancamento(MENOR, brl("1.00"), Direction.DEBIT, quando, null)),
                    "bookedAt");
            nadaGravado();
        }
    }

    @ParameterizedTest
    @CsvSource({"Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Tokyo"})
    void deve_comecar_o_piso_no_primeiro_instante_de_1900_no_fuso_da_pessoa(String fuso) {
        // prova: o piso é o dia local, e a guarda anterior à conversão não o estreita · mata: piso em UTC; guarda sem
        // folga de fuso
        livro.fuso = fuso;
        Instant piso = LocalDate.of(1900, 1, 1).atStartOfDay(ZoneId.of(fuso)).toInstant();

        recusaNoCampo(() -> servico.create(lancamento(MENOR, brl("1.00"), Direction.DEBIT, piso.minusSeconds(1),
                null)), "bookedAt");
        nadaGravado();
        assertThat(servico.create(lancamento(MENOR, brl("1.00"), Direction.DEBIT, piso, null)).bookedAt())
                .isEqualTo(piso);
    }

    @Test
    void deve_recusar_a_data_futura_tambem_na_edicao() {
        // prova: o PATCH tem a mesma regra · mata: regra só na criação
        Transaction criada = lancado(MENOR, "1.00", Direction.DEBIT, null);

        recusaNoCampo(() -> servico.update(edicao(criada, null, null, null, AGORA.plusSeconds(172_800), null,
                Set.of())), "bookedAt");

        assertThat(livro.linhas.get(criada.id())).isEqualTo(criada);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"GASTO, CREDIT", "RECEITA, DEBIT", "TRANSFERENCIA, DEBIT",
        "TRANSFERENCIA, CREDIT", "OUTRA, DEBIT"})
    void deve_recusar_a_categoria_que_nao_combina_com_a_direcao_ou_que_nao_se_ve(String qual, Direction direcao) {
        // prova: kind contra direction (G2) e a categoria alheia no corpo · mata: kind não conferido; TRANSFER aceita no
        // lançamento manual; categoria inexistente gravada
        UUID categoria = switch (qual) {
            case "GASTO" -> GASTO;
            case "RECEITA" -> RECEITA;
            case "TRANSFERENCIA" -> TRANSFERENCIA;
            default -> UUID.randomUUID();
        };

        recusaNoCampo(() -> lancado(MENOR, "1.00", direcao, categoria), "categoryId");

        nadaGravado();
    }

    @Test
    void deve_conferir_a_categoria_contra_a_direcao_resultante_na_edicao() {
        // prova: PATCH de um lado só confere o par que vai ficar · mata: conferir só quando os dois vêm juntos
        Transaction comGasto = lancado(MENOR, "1.00", Direction.DEBIT, GASTO);

        recusaNoCampo(() -> servico.update(edicao(comGasto, null, null, Direction.CREDIT, null, null, Set.of())),
                "direction");
        recusaNoCampo(() -> servico.update(edicao(comGasto, null, null, null, null, RECEITA, Set.of())),
                "categoryId");
        assertThat(livro.linhas.get(comGasto.id())).isEqualTo(comGasto);

        Transaction virada = servico.update(edicao(comGasto, null, null, Direction.CREDIT, null, RECEITA, Set.of()));
        Transaction semCategoria = servico.update(edicao(virada, null, null, Direction.DEBIT, null, null,
                Set.of("categoryId")));

        assertThat(virada.categoryId()).isEqualTo(RECEITA);
        assertThat(semCategoria.categoryId()).isNull();
        assertThat(semCategoria.categorySource()).isEqualTo(Transaction.CategorySource.NONE);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo("99.00");
    }

    @Test
    void deve_travar_a_categoria_antes_da_linha_e_a_linha_antes_da_conta() {
        // prova: a ordem única de trava da 4.5, com a categoria à frente (G4) · mata: categoria lida depois da linha
        // (deadlock com a exclusão dela); saldo antes da linha
        Transaction criada = lancado(MENOR, "1.00", Direction.DEBIT, null);
        livro.passos.clear();

        servico.update(edicao(criada, null, "2.00", null, null, GASTO, Set.of()));

        assertThat(livro.passos).containsSubsequence("categoria", "linha", "saldo:" + MENOR);
        livro.passos.clear();
        servico.delete(ANA, criada.id(), IP);
        assertThat(livro.passos).containsSubsequence("linha", "saldo:" + MENOR);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "50.00, -, 50.00", "-, CREDIT, 130.00", "45.00, CREDIT, 145.00", "-, -, 70.00"})
    void deve_desfazer_o_efeito_antigo_e_aplicar_o_novo_na_mesma_conta(String valor, Direction direcao,
            String saldo) {
        // prova: trocar valor, direção ou os dois · mata: aplicar sem desfazer; desfazer com o valor novo; o efeito
        // reaplicado numa edição que não o muda; versão que não sobe
        Transaction criada = lancado(MENOR, "30.00", Direction.DEBIT, null);

        Transaction editada = servico.update(edicao(criada, null, valor, direcao, null, null, Set.of()));

        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(saldo);
        assertThat(editada.version()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"0198a1b2-c3d4-7e5f-8a9b-0000000000a1, 0198a1b2-c3d4-7e5f-8a9b-0000000000a2",
        "0198a1b2-c3d4-7e5f-8a9b-0000000000a2, 0198a1b2-c3d4-7e5f-8a9b-0000000000a1"})
    void deve_mover_as_duas_contas_na_ordem_do_id_quando_a_conta_muda(UUID de, UUID para) {
        // prova: 4.5 regra 2 nas duas direções · mata: antiga primeiro; nova primeiro; mover só uma das duas
        Transaction criada = lancado(de, "30.00", Direction.DEBIT, null);
        livro.passos.clear();

        servico.update(edicao(criada, para, "40.00", null, null, null, Set.of()));

        assertThat(livro.passos).containsSubsequence("saldo:" + MENOR, "saldo:" + MAIOR);
        assertThat(livro.saldos.get(de)).isEqualByComparingTo("100.00");
        assertThat(livro.saldos.get(para)).isEqualByComparingTo("60.00");
    }

    @Test
    void deve_exigir_a_moeda_da_conta_de_destino() {
        // prova: D4 na troca de conta · mata: levar o valor em reais para a conta em dólar
        Transaction criada = lancado(MENOR, "30.00", Direction.DEBIT, null);

        recusaNoCampo(() -> servico.update(edicao(criada, EM_DOLAR, null, null, null, null, Set.of())), "accountId");
        recusaNoCampo(() -> servico.update(edicao(criada, UUID.randomUUID(), null, null, null, null, Set.of())),
                "accountId");
        recusaNoCampo(() -> servico.update(edicao(criada, null, "0.00", null, null, null, Set.of())), "amount");

        assertThat(livro.saldos.get(EM_DOLAR)).isEqualTo(ABERTURA);
        assertThat(livro.linhas.get(criada.id())).isEqualTo(criada);
    }

    @Test
    void deve_distinguir_a_versao_velha_do_que_nao_existe_sem_mexer_no_saldo() {
        // prova: 409 e 404 · mata: 404 na versão velha; saldo movido antes de a escrita pegar; exclusão repetida que
        // desfaz duas vezes
        Transaction criada = lancado(MENOR, "30.00", Direction.DEBIT, null);
        servico.update(edicao(criada, null, "10.00", null, null, null, Set.of()));
        BigDecimal saldo = livro.saldos.get(MENOR);

        assertThatThrownBy(() -> servico.update(edicao(criada, null, "99.00", null, null, null, Set.of())))
                .isInstanceOf(ConflitoException.class);
        assertThatThrownBy(() -> servico.update(new UpdateTransaction.Command(ANA, UUID.randomUUID(), 0, null, null,
                null, null, "Teste", null, null, null, null, Set.of(), null, IP)))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(saldo);

        servico.delete(ANA, criada.id(), IP);
        assertThatThrownBy(() -> servico.delete(ANA, criada.id(), IP))
                .isInstanceOf(RecursoNaoEncontradoException.class);
        assertThat(livro.saldos.get(MENOR)).isEqualByComparingTo(ABERTURA);
        assertThat(servico.find(ANA, criada.id())).isEmpty();
    }
}
