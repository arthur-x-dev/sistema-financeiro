package com.fintrack.transactions.application;

import static com.fintrack.transactions.application.LivroDeTeste.ABERTURA;
import static com.fintrack.transactions.application.LivroDeTeste.ANA;
import static com.fintrack.transactions.application.LivroDeTeste.EM_DINAR;
import static com.fintrack.transactions.application.LivroDeTeste.EM_IENE;
import static com.fintrack.transactions.application.LivroDeTeste.GASTO;
import static com.fintrack.transactions.application.LivroDeTeste.MAIOR;
import static com.fintrack.transactions.application.LivroDeTeste.MENOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.categories.application.port.in.Categorizer;
import com.fintrack.categories.application.port.in.CategoryRule;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.Transaction.Status;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** M-0055: parcelas e data futura, com as portas em memória ({@link LivroDeTeste}). */
@Tag("seguranca")
class ParcelasServiceTest {

    /** 2026-03-03 23:00 em São Paulo; já é dia 4 em Tóquio. */
    private static final Instant AGORA = Instant.parse("2026-03-04T02:00:00Z");
    private static final Instant ONTEM = Instant.parse("2026-03-02T15:00:00Z");
    private static final Instant FUTURA = Instant.parse("2026-04-10T15:00:00Z");
    private static final String IP = "203.0.113.7";

    private final LivroDeTeste livro = new LivroDeTeste();
    private final TransactionService servico = livro.servico(Clock.fixed(AGORA, ZoneOffset.UTC));

    private Transaction criar(UUID conta, Money valor, Instant quando, Integer parcelas, UUID categoria,
            List<String> tags) {
        return servico.create(new CreateTransaction.Command(ANA, conta, valor, Direction.DEBIT, quando,
                "Teste Compra", "Teste Loja", categoria, "test-nota-reservada", true, tags, parcelas, null, IP));
    }

    private Transaction criar(String valor, Instant quando, Integer parcelas) {
        return criar(MENOR, Money.of(valor, "BRL"), quando, parcelas, null, List.of());
    }

    private List<Transaction> parcelas() {
        return livro.linhas.values().stream()
                .sorted(Comparator.comparing((Transaction t) -> t.installment().number())).toList();
    }

    private UpdateTransaction.Command edicao(Transaction t, UUID conta, String valor, Direction direcao,
            Instant quando, String descricao) {
        return new UpdateTransaction.Command(ANA, t.id(), t.version(), conta,
                valor == null ? null : Money.of(valor, "BRL"), direcao, quando, descricao, null, null, null, null,
                Set.of(), null, IP);
    }

    private Transaction mudar(Transaction t, UUID conta, String valor, Direction direcao, Instant quando) {
        return servico.update(edicao(t, conta, valor, direcao, quando, null));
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

    private void saldo(UUID conta, String esperado) {
        assertThat(livro.saldos.get(conta)).isEqualByComparingTo(esperado);
    }

    // ---- a divisão -------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "BRL|100.00|3|33.34 33.33 33.33", "BRL|0.05|2|0.03 0.02", "BRL|10.00|4|2.50 2.50 2.50 2.50",
        "JPY|100|3|34 33 33", "KWD|1.000|3|0.334 0.333 0.333"})
    void deve_dividir_o_total_com_a_sobra_na_primeira_nas_casas_da_moeda(String moeda, String total, int n,
            String esperadas) {
        // prova: Money.split na ordem das parcelas · mata: sobra na última ou espalhada; duas casas fixas; o total
        // repetido em cada parcela
        UUID conta = moeda.equals("JPY") ? EM_IENE : moeda.equals("KWD") ? EM_DINAR : MENOR;

        Transaction primeira = criar(conta, Money.of(total, moeda), ONTEM, n, null, List.of());

        assertThat(parcelas()).extracting(t -> t.amount().amount().toPlainString())
                .containsExactlyElementsOf(Arrays.asList(esperadas.split(" ")));
        assertThat(primeira).isEqualTo(parcelas().get(0));
    }

    @ParameterizedTest
    @CsvSource({"BRL, 0.01, 2", "BRL, 0.47, 48", "JPY, 47, 48", "KWD, 0.047, 48"})
    void deve_recusar_o_total_menor_que_uma_unidade_minima_por_parcela(String moeda, String total, int n) {
        // prova: nenhuma parcela zero · mata: sem a conferência (violação do check, 500); conferir em centavos fixos
        UUID conta = moeda.equals("JPY") ? EM_IENE : moeda.equals("KWD") ? EM_DINAR : MENOR;

        recusaNoCampo(() -> criar(conta, Money.of(total, moeda), ONTEM, n, null, List.of()), "amount");

        nadaGravado();
    }

    @Test
    void deve_aceitar_o_total_de_exatamente_uma_unidade_minima_por_parcela() {
        // prova: a borda · mata: `<=` no lugar de `<`
        criar("0.48", ONTEM, 48);

        assertThat(parcelas()).hasSize(48).allSatisfy(t -> assertThat(t.amount()).isEqualTo(Money.of("0.01", "BRL")));
    }

    // ---- o que nasce -----------------------------------------------------------------------------------------------

    @Test
    void deve_criar_as_parcelas_iguais_em_tudo_menos_no_numero_no_valor_na_data_e_no_estado() {
        // prova: a criação · mata: motor ou categoria uma vez por parcela; tags só na primeira; grupo por linha; número
        // começando em 0; descrição, nota, estabelecimento ou international perdidos; trilha de uma só; versão 1;
        // saldo de cada parcela antes de gravar as linhas; tag antes do saldo
        livro.sugestao = new Categorizer.Match(GASTO, UUID.randomUUID(), CategoryRule.Source.USER);

        Transaction primeira = criar(MENOR, Money.of("90.00", "BRL"), ONTEM, 3, null, List.of("viagem"));

        assertThat(livro.consultados).hasSize(1);
        assertThat(parcelas()).extracting(t -> t.installment().number()).containsExactly(1, 2, 3);
        assertThat(parcelas()).allSatisfy(t -> {
            assertThat(t.installment().groupId()).isEqualTo(primeira.installment().groupId()).isNotNull();
            assertThat(t.installment().total()).isEqualTo(3);
            assertThat(t.categoryId()).isEqualTo(GASTO);
            assertThat(t.categorySource()).isEqualTo(Transaction.CategorySource.RULE);
            assertThat(t.description()).isEqualTo("Teste Compra");
            assertThat(t.merchantName()).isEqualTo("Teste Loja");
            assertThat(t.notes()).isEqualTo("test-nota-reservada");
            assertThat(t.international()).isTrue();
            assertThat(t.tags()).containsExactly("viagem");
            assertThat(t.transferGroupId()).isNull();
            assertThat(t.version()).isZero();
            assertThat(t.createdAt()).isEqualTo(AGORA);
        });
        assertThat(livro.auditados).extracting(e -> e.acao())
                .containsExactly("TRANSACTION_CREATED", "TRANSACTION_CREATED", "TRANSACTION_CREATED");
        assertThat(livro.auditados).extracting(e -> e.idDaEntidade())
                .containsExactlyInAnyOrderElementsOf(livro.linhas.keySet());
        assertThat(livro.passos).containsSubsequence("linha", "linha", "linha", "saldo:" + MENOR, "tags", "tags",
                "tags");
        assertThat(livro.passos.lastIndexOf("linha")).isLessThan(livro.passos.indexOf("saldo:" + MENOR));
        assertThat(livro.passos).noneMatch(p -> p.startsWith("fora:") && !p.equals("fora:trilha"));
        assertThat(livro.transacoesAbertas).isEqualTo(1);
    }

    @Test
    void deve_travar_a_categoria_escolhida_uma_vez_so_antes_das_linhas() {
        // prova: a ordem de trava da 4.5 com n linhas · mata: trava da categoria dentro do laço, depois de uma linha
        criar(MENOR, Money.of("90.00", "BRL"), ONTEM, 3, GASTO, List.of());

        assertThat(livro.passos).filteredOn("categoria"::equals).hasSize(1);
        assertThat(livro.passos.indexOf("categoria")).isLessThan(livro.passos.indexOf("linha"));
    }

    @Test
    void deve_deixar_sem_dados_de_parcela_o_lancamento_sem_installments() {
        // prova: o lançamento comum não muda · mata: grupo de uma parcela só
        assertThat(criar("10.00", ONTEM, null).installment()).isNull();
    }

    // ---- as datas --------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', value = {
        // dia 31 no último dia do mês curto, sem grudar no dia menor
        "America/Sao_Paulo|2026-01-31T15:00:00Z|2026-02-28T15:00:00Z 2026-03-31T15:00:00Z 2026-04-30T15:00:00Z",
        "America/Sao_Paulo|2027-01-30T15:00:00Z|2027-02-28T15:00:00Z 2027-03-30T15:00:00Z",
        // ano bissexto, e 1900, que não é
        "America/Sao_Paulo|2027-12-29T15:00:00Z|2028-01-29T15:00:00Z 2028-02-29T15:00:00Z 2028-03-29T15:00:00Z",
        "Etc/UTC|1900-01-31T12:00:00Z|1900-02-28T12:00:00Z 1900-03-31T12:00:00Z",
        // o dia é o do fuso: 28/02 23h em São Paulo é 01/03 em UTC
        "America/Sao_Paulo|2026-03-01T02:00:00Z|2026-03-29T02:00:00Z 2026-04-29T02:00:00Z",
        // horário de verão: a hora local se mantém, a que não existe avança, e a repetida é a primeira
        "America/New_York|2026-02-08T07:30:00Z|2026-03-08T07:30:00Z 2026-04-08T06:30:00Z",
        "America/New_York|2026-10-01T05:30:00Z|2026-11-01T05:30:00Z 2026-12-01T06:30:00Z",
        // a primeira parcela é o instante enviado, mesmo sendo a segunda ocorrência da hora
        "America/New_York|2026-11-01T06:30:00Z|2026-12-01T06:30:00Z"})
    void deve_por_uma_parcela_por_mes_no_fuso_da_pessoa(String fuso, Instant primeira, String seguintes) {
        // prova: D5 e o dia 31 · mata: somar 30 dias; somar um mês à parcela anterior; contar em UTC; fuso fixo;
        // reconverter a primeira
        livro.fuso = fuso;
        List<Instant> esperadas = new java.util.ArrayList<>(List.of(primeira));
        Arrays.stream(seguintes.split(" ")).map(Instant::parse).forEach(esperadas::add);

        criar("100.00", primeira, esperadas.size());

        assertThat(parcelas()).extracting(Transaction::bookedAt).containsExactlyElementsOf(esperadas);
    }

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2031-03-04T02:59:59Z, true", "America/Sao_Paulo, 2031-03-04T03:00:00Z, false",
        "Pacific/Kiritimati, 2031-03-04T09:59:59Z, true", "Pacific/Kiritimati, 2031-03-04T10:00:00Z, false"})
    void deve_aceitar_data_ate_cinco_anos_depois_de_hoje_no_fuso(String fuso, Instant quando, boolean aceita) {
        // prova: G1, o teto do futuro · mata: sem teto; teto em instante ou em UTC; 5 anos de 365 dias
        livro.fuso = fuso;

        if (aceita) {
            assertThat(criar("1.00", quando, null).status()).isEqualTo(Status.PENDING);
        } else {
            recusaNoCampo(() -> criar("1.00", quando, null), "bookedAt");
            nadaGravado();
        }
    }

    @Test
    void deve_medir_o_teto_so_pela_data_enviada_e_nao_pela_ultima_parcela() {
        // prova: G1 · mata: recusar a compra cuja última parcela passa do teto
        criar("48.00", Instant.parse("2031-03-03T12:00:00Z"), 48);

        assertThat(parcelas()).hasSize(48);
        assertThat(parcelas().get(47).bookedAt()).isEqualTo(Instant.parse("2035-02-03T12:00:00Z"));
    }

    // ---- o estado pela data (D8) -----------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
        "America/Sao_Paulo, 2026-03-04T02:59:59Z, POSTED", "America/Sao_Paulo, 2026-03-04T03:00:00Z, PENDING",
        "Asia/Tokyo, 2026-03-04T14:59:59Z, POSTED", "Asia/Tokyo, 2026-03-04T15:00:00Z, PENDING",
        "Pacific/Honolulu, 2026-03-04T10:00:00Z, PENDING"})
    void deve_efetivar_o_que_e_de_hoje_e_deixar_pendente_e_fora_do_saldo_o_que_e_de_amanha(String fuso,
            Instant quando, Status estado) {
        // prova: D8 por dia no fuso · mata: comparar instantes; dia em UTC; pendente somando ao saldo
        livro.fuso = fuso;

        assertThat(criar("30.00", quando, null).status()).isEqualTo(estado);
        saldo(MENOR, estado == Status.POSTED ? "70.00" : "100.00");
    }

    @Test
    void deve_tirar_do_saldo_so_as_parcelas_ja_vencidas() {
        // prova: cada parcela com o estado da própria data · mata: estado da primeira em todas; somar o total
        criar("40.00", Instant.parse("2026-01-04T15:00:00Z"), 4);

        assertThat(parcelas()).extracting(Transaction::status)
                .containsExactly(Status.POSTED, Status.POSTED, Status.PENDING, Status.PENDING);
        saldo(MENOR, "80.00");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"-", "3"})
    void deve_recusar_a_conta_excluida_mesmo_sem_nada_a_somar(Integer parcelas) {
        // prova: a conta é travada e conferida também no que nasce pendente · mata: só mover o saldo quando há
        // efetivada (a pendente nasce numa conta excluída, e o job falha para sempre)
        livro.contaSumida = MENOR;

        recusaNoCampo(() -> criar("30.00", FUTURA, parcelas), "accountId");

        assertThat(livro.linhas).isEmpty();
    }

    // ---- a edição --------------------------------------------------------------------------------------------------

    @Test
    void deve_recalcular_o_estado_e_o_saldo_uma_vez_so_nos_dois_sentidos() {
        // prova: PATCH da data · mata: estado mantido; efeito não desfeito; efeito aplicado duas vezes; versão parada
        Transaction t = criar("30.00", ONTEM, null);

        Transaction adiada = mudar(t, null, null, null, FUTURA);

        assertThat(adiada.status()).isEqualTo(Status.PENDING);
        assertThat(adiada.version()).isEqualTo(1);
        saldo(MENOR, "100.00");
        Transaction outra = mudar(adiada, null, null, null, FUTURA.plusSeconds(86_400));
        saldo(MENOR, "100.00");
        Transaction antecipada = mudar(outra, null, null, null, ONTEM);

        assertThat(antecipada.status()).isEqualTo(Status.POSTED);
        saldo(MENOR, "70.00");
        mudar(antecipada, null, null, null, ONTEM.plusSeconds(60));
        saldo(MENOR, "70.00");
    }

    @Test
    void deve_usar_o_valor_o_sentido_e_a_conta_novos_quando_a_data_muda_junto() {
        // prova: o desfeito é o antigo e o aplicado é o novo, cada um só se efetivado · mata: diferença calculada sem o
        // estado; desfazer a pendente; aplicar o valor antigo
        Transaction t = criar("30.00", ONTEM, null);

        Transaction adiada = mudar(t, MAIOR, "50.00", Direction.CREDIT, FUTURA);

        saldo(MENOR, "100.00");
        saldo(MAIOR, "100.00");
        mudar(adiada, MENOR, "20.00", null, ONTEM);

        saldo(MENOR, "120.00");
        saldo(MAIOR, "100.00");
    }

    @Test
    void deve_editar_valor_sentido_e_conta_da_pendente_sem_mexer_no_saldo() {
        // prova: D8 na edição · mata: moverDiferenca sem olhar o estado
        Transaction t = criar("30.00", FUTURA, null);

        t = mudar(t, null, "50.00", null, null);
        t = mudar(t, null, null, Direction.CREDIT, null);
        t = mudar(t, MAIOR, null, null, null);

        assertThat(t.status()).isEqualTo(Status.PENDING);
        saldo(MENOR, "100.00");
        saldo(MAIOR, "100.00");
    }

    @Test
    void deve_recusar_a_conta_nova_excluida_tambem_na_pendente() {
        // prova: a troca de conta trava a de destino mesmo sem nada a somar · mata: pular o movimento na pendente
        Transaction t = criar("30.00", FUTURA, null);
        livro.contaSumida = MAIOR;

        recusaNoCampo(() -> mudar(t, MAIOR, null, null, null), "accountId");

        assertThat(livro.linhas.get(t.id())).isEqualTo(t);
    }

    @Test
    void deve_deixar_o_estado_como_esta_quando_a_data_nao_vem() {
        // prova: G5; quem efetiva a vencida é o job, e o fuso novo não desefetiva (D5) · mata: recalcular em toda
        // edição
        Transaction pendente = criar("30.00", FUTURA, null);
        TransactionService depois = livro.servico(Clock.fixed(FUTURA.plusSeconds(172_800), ZoneOffset.UTC));
        Transaction efetivada = criar("10.00", Instant.parse("2026-03-03T23:00:00Z"), null);
        livro.fuso = "Pacific/Pago_Pago";

        assertThat(depois.update(edicao(pendente, null, null, null, null, "Teste Outra")).status())
                .isEqualTo(Status.PENDING);
        livro.fuso = "Pacific/Kiritimati";
        assertThat(servico.update(edicao(efetivada, null, null, null, null, "Teste Outra")).status())
                .isEqualTo(Status.POSTED);
        saldo(MENOR, "90.00");
    }

    @Test
    void deve_editar_e_apagar_uma_parcela_sem_tocar_nas_outras() {
        // prova: cada parcela é sozinha, e excluir a pendente não devolve o que nunca entrou · mata: apagar ou editar o
        // grupo; devolver a pendente; perder os dados de parcela na edição
        criar("90.00", ONTEM, 3);
        List<Transaction> antes = parcelas();

        servico.delete(ANA, antes.get(2).id(), IP);
        saldo(MENOR, "70.00");
        Transaction editada = mudar(antes.get(1), null, "99.00", null, null);

        assertThat(editada.installment()).isEqualTo(antes.get(1).installment());
        assertThat(parcelas()).containsExactly(antes.get(0), editada);
        saldo(MENOR, "70.00");
        servico.delete(ANA, antes.get(0).id(), IP);
        saldo(MENOR, "100.00");
    }

    @Test
    void deve_corrigir_a_categoria_da_pendente_sem_efetivar() {
        // prova: o PUT de categoria mantém estado e parcela · mata: regravar como efetivada; perder o grupo
        criar("90.00", FUTURA, 2);
        Transaction t = parcelas().get(0);

        Transaction corrigida = servico.categorize(
                new CategorizeTransaction.Command(ANA, t.id(), t.version(), GASTO, IP));

        assertThat(corrigida.status()).isEqualTo(Status.PENDING);
        assertThat(corrigida.installment()).isEqualTo(t.installment());
        assertThat(livro.saldos.values()).containsOnly(ABERTURA);
    }

    @Test
    void deve_manter_valor_e_texto_das_parcelas_fora_do_to_string() {
        // prova: nada da pessoa em log · mata: toString gerado que inclua o valor ou o texto
        Transaction t = criar("12.34", ONTEM, 2);
        String textos = t.toString() + t.installment()
                + new CreateTransaction.Command(ANA, MENOR, new Money(new BigDecimal("12.34"),
                        t.amount().currency()), Direction.DEBIT, ONTEM, "Teste Compra", null, null, null, false,
                        List.of(), 2, null, IP);

        assertThat(textos).doesNotContain("12.34", "6.17", "Teste Compra", "test-nota-reservada");
    }
}
