package com.fintrack.integrations.infrastructure.statement;

import static com.fintrack.integrations.infrastructure.statement.Extratos.BRL;
import static com.fintrack.integrations.infrastructure.statement.Extratos.CABECALHO;
import static com.fintrack.integrations.infrastructure.statement.Extratos.CONTA;
import static com.fintrack.integrations.infrastructure.statement.Extratos.CP1252;
import static com.fintrack.integrations.infrastructure.statement.Extratos.FUSO;
import static com.fintrack.integrations.infrastructure.statement.Extratos.PADRAO;
import static com.fintrack.integrations.infrastructure.statement.Extratos.contexto;
import static com.fintrack.integrations.infrastructure.statement.Extratos.csv;
import static com.fintrack.integrations.infrastructure.statement.Extratos.descricoes;
import static com.fintrack.integrations.infrastructure.statement.Extratos.erro;
import static com.fintrack.integrations.infrastructure.statement.Extratos.ids;
import static com.fintrack.integrations.infrastructure.statement.Extratos.recusa;
import static com.fintrack.integrations.infrastructure.statement.Extratos.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.ExternalTransaction.Direction;
import com.fintrack.integrations.domain.port.InvalidPayloadException.Reason;
import com.fintrack.integrations.domain.statement.CsvLayout;
import com.fintrack.integrations.domain.statement.LineError.Code;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementContext;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0062: o leitor de CSV, com o layout que a pessoa informa (D7). */
class CsvParserTest {

    private static final String PRIMEIRA = "cd87e8a988eec96b89cf5ebe22c4a8c4385b7eb498b14f7f2f492f82d546c703";
    private static final String SEGUNDA = "39124f933aa2b4bf2c29a8736c3237fa001dd99ac34188d803fb71f9022a95d0";

    private final CsvParser leitor = new CsvParser();

    private Statement parse(byte[] arquivo, CsvLayout layout) {
        return leitor.parse(arquivo, contexto(layout));
    }

    private Statement ler(String linhas) {
        return parse(csv(linhas), PADRAO);
    }

    private static CsvLayout layout(CsvLayout.Separator separador, int pular, CsvLayout.DateFormat data,
            CsvLayout.DecimalSeparator decimal, CsvLayout.Amounts valores) {
        return new CsvLayout(separador, pular, 1, data, 3, decimal, valores);
    }

    private static final CsvLayout.Amounts COM_SINAL = new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT);

    @Test
    void deve_ler_o_extrato_brasileiro() {
        // prova: o modelo único, o meio-dia da pessoa e o id da 5.2, fixado · mata: moeda fixa; meia-noite;
        // normalização com a localidade da máquina (turco); id sem a conta, o sentido ou a posição
        Statement lido = ler("01/12/2026;-12,50;  Padaria  São JOÃO \n02/12/2026;1.500,00;SALARIO\n");

        assertThat(lido.currency()).isEqualTo(BRL);
        assertThat(lido.errors()).isEmpty();
        ExternalTransaction primeira = lido.items().getFirst();
        assertThat(primeira.externalId()).isEqualTo(PRIMEIRA);
        assertThat(primeira.externalAccountId()).isEqualTo(CONTA.toString());
        assertThat(primeira.amount()).isEqualTo(Money.of("12.50", "BRL"));
        assertThat(primeira.direction()).isEqualTo(Direction.DEBIT);
        assertThat(primeira.status()).isEqualTo(ExternalTransaction.Status.POSTED);
        assertThat(primeira.bookedAt()).isEqualTo(Instant.parse("2026-12-01T15:00:00Z"));
        assertThat(primeira.description()).isEqualTo("Padaria São JOÃO");
        assertThat(primeira.merchantName()).isNull();
        assertThat(lido.items().getLast().amount()).isEqualTo(Money.of("1500.00", "BRL"));
        assertThat(lido.items().getLast().direction()).isEqualTo(Direction.CREDIT);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "COMMA | 1.234          | 1234.00",
        "COMMA | 1.234.567,8    | 1234567.80",
        "COMMA | 1234,56        | 1234.56",
        "COMMA | R$ 1.234,56    | 1234.56",
        "COMMA | -R$ 7          | 7.00",
        "COMMA | R$\u00a0-7,00  | 7.00",
        "DOT   | 1,234.56       | 1234.56",
        "DOT   | -12.5          | 12.50",
    })
    void deve_ler_o_valor_pelo_separador_decimal_informado(CsvLayout.DecimalSeparator decimal, String texto,
            String valor) {
        // prova: «1.234» não é ambíguo quando a pessoa disse qual é o decimal · mata: adivinhar pelo conteúdo
        CsvLayout l = layout(CsvLayout.Separator.SEMICOLON, 0, CsvLayout.DateFormat.DMY, decimal, COM_SINAL);

        Statement lido = parse(utf8("01/12/2026;" + texto + ";x\n"), l);

        assertThat(lido.errors()).isEmpty();
        assertThat(lido.items().getFirst().amount()).isEqualTo(Money.of(valor, "BRL"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "COMMA | 1.23                | INVALID_AMOUNT",
        "COMMA | 12.34,00            | INVALID_AMOUNT",
        "COMMA | 1,234.56            | INVALID_AMOUNT",
        "COMMA | 1,005               | INVALID_AMOUNT",
        "COMMA | 10,00 D             | INVALID_AMOUNT",
        "COMMA | (10,00)             | INVALID_AMOUNT",
        "COMMA | \u221210,00          | INVALID_AMOUNT",
        "COMMA | 10,00-              | INVALID_AMOUNT",
        "COMMA | ''                  | INVALID_AMOUNT",
        "COMMA | 9999999999999999,00 | INVALID_AMOUNT",
        "COMMA | -0,00               | ZERO_AMOUNT",
        "DOT   | 1.234               | INVALID_AMOUNT",
        "DOT   | 1234,56             | INVALID_AMOUNT",
    })
    void nao_deve_adivinhar_valor_fora_do_formato(CsvLayout.DecimalSeparator decimal, String texto, Code codigo) {
        // prova: agrupamento errado é erro · mata: apagar os pontos (1.23 vira 123); arredondar; aceitar o resto
        CsvLayout l = layout(CsvLayout.Separator.SEMICOLON, 0, CsvLayout.DateFormat.DMY, decimal, COM_SINAL);

        Statement lido = parse(utf8("01/12/2026;" + texto + ";x\n"), l);

        assertThat(lido.items()).isEmpty();
        assertThat(lido.errors()).containsExactly(erro(1, codigo));
    }

    @Test
    void deve_inverter_o_sentido_na_fatura_de_cartao() {
        // prova: compra positiva é débito quando a pessoa diz · mata: sinal fixo
        CsvLayout fatura = layout(CsvLayout.Separator.SEMICOLON, 0, CsvLayout.DateFormat.DMY,
                CsvLayout.DecimalSeparator.COMMA,
                new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_CREDIT));

        assertThat(parse(utf8("01/12/2026;10,00;compra\n02/12/2026;-10,00;pagamento\n"), fatura).items())
                .extracting(ExternalTransaction::direction).containsExactly(Direction.DEBIT, Direction.CREDIT);
    }

    @Test
    void deve_ler_colunas_separadas_de_debito_e_credito() {
        // prova: exatamente uma das duas preenchida; o menos no débito é tolerado; zero vale por vazio
        // · mata: somar as duas; vazio lido como zero; crédito negativo virando débito
        CsvLayout duas = new CsvLayout(CsvLayout.Separator.SEMICOLON, 0, 1, CsvLayout.DateFormat.DMY, 2,
                CsvLayout.DecimalSeparator.COMMA, new CsvLayout.DebitCredit(3, 4));
        String linhas = """
                01/12/2026;a;5,00;
                01/12/2026;b;;6,00
                01/12/2026;c;-7,00;0,00
                01/12/2026;d;1,00;1,00
                01/12/2026;e;;
                01/12/2026;f;;-1,00
                """;

        Statement lido = parse(utf8(linhas), duas);

        assertThat(lido.items()).extracting(t -> t.direction() + " " + t.amount().amount())
                .containsExactly("DEBIT 5.00", "CREDIT 6.00", "DEBIT 7.00");
        assertThat(lido.errors()).containsExactly(erro(4, Code.INVALID_AMOUNT), erro(5, Code.INVALID_AMOUNT),
                erro(6, Code.INVALID_AMOUNT));
    }

    @Test
    void deve_respeitar_aspas_com_separador_quebra_de_linha_e_aspas_dobradas() {
        // prova: RFC 4180, e a linha é a física em que o registro começa · mata: split no separador; contar registros
        String linhas = "01/12/2026;\"-1,00\";\"a; b\"\n"
                + "01/12/2026;-1,00;\"duas\nlinhas \"\"aqui\"\"\"\n"
                + "01/12/2026;-1,00;TV 50\" exemplo\n"
                + "xx;-1,00;y\n"
                + "01/12/2026;-1,00;\"a\"b\n"
                + "01/12/2026;-2,00;fim\n";

        Statement lido = ler(linhas);

        assertThat(descricoes(lido)).containsExactly("a; b", "duas linhas \"aqui\"", "TV 50\" exemplo", "fim");
        // cabeçalho na 1, a quebra dentro das aspas ocupa a 3 e a 4
        assertThat(lido.errors()).containsExactly(erro(6, Code.INVALID_DATE), erro(7, Code.MALFORMED_QUOTE));
    }

    @Test
    void deve_recusar_o_arquivo_com_aspas_abertas() {
        // prova: aspas sem par engoliriam o resto em silêncio · mata: fechar no fim do arquivo
        recusa(() -> ler("01/12/2026;-1,00;\"abc\n02/12/2026;-1,00;def\n"), Reason.UNCLOSED_QUOTE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    void deve_aceitar_qualquer_fim_de_linha_e_pular_linha_vazia(String fim) {
        // prova: CRLF, LF e CR; linha vazia ou só de separadores não é erro, mas conta na numeração
        // · mata: \r no último campo; linha vazia como erro; numeração que ignora vazias
        String arquivo = String.join(fim, "Data;Valor;Descrição", "", "01/12/2026;-1,00;a", ";;;", "  ", "x;-1,00;b",
                "02/12/2026;-1,00;c") + fim;

        Statement lido = parse(utf8(arquivo), PADRAO);

        assertThat(descricoes(lido)).containsExactly("a", "c");
        assertThat(lido.errors()).containsExactly(erro(6, Code.INVALID_DATE));
    }

    @Test
    void deve_ler_utf8_com_bom_e_windows_1252() {
        // prova: o que o Excel e o banco gravam · mata: BOM na primeira célula; UTF-8 presumido
        CsvLayout semCabecalho = layout(CsvLayout.Separator.SEMICOLON, 0, CsvLayout.DateFormat.DMY,
                CsvLayout.DecimalSeparator.COMMA, COM_SINAL);
        String linha = "01/12/2026;-1,00;Açaí – 2 €\n";

        for (byte[] arquivo : List.of(utf8("\uFEFF" + linha), utf8(linha), linha.getBytes(CP1252))) {
            Statement lido = parse(arquivo, semCabecalho);
            assertThat(lido.errors()).isEmpty();
            assertThat(descricoes(lido)).containsExactly("Açaí – 2 €");
        }
    }

    @Test
    void deve_pular_o_preambulo_e_separar_por_virgula_ou_tabulacao() {
        // prova: linhas do banco antes do cabeçalho; os três separadores · mata: pular só uma; separador fixo
        String virgula = "Extrato Exemplo\nPeriodo,dezembro\n\nData,Valor,Descrição\n2026-12-01,\"-1.234,50\",a\n";
        CsvLayout comVirgula = layout(CsvLayout.Separator.COMMA, 4, CsvLayout.DateFormat.YMD,
                CsvLayout.DecimalSeparator.COMMA, COM_SINAL);
        CsvLayout comTab = layout(CsvLayout.Separator.TAB, 0, CsvLayout.DateFormat.YMD,
                CsvLayout.DecimalSeparator.DOT, COM_SINAL);

        assertThat(parse(utf8(virgula), comVirgula).items()).extracting(t -> t.amount().amount().toPlainString())
                .containsExactly("1234.50");
        assertThat(descricoes(parse(utf8("2026-12-01\t-1.00\ta; b, c\n"), comTab))).containsExactly("a; b, c");
    }

    @Test
    void deve_recusar_a_linha_com_coluna_a_menos_ou_a_mais() {
        // prova: separador solto na descrição não desloca colunas em silêncio; separador no fim é tolerado
        // · mata: ler por índice sem conferir; recusar a linha que termina em ";"
        Statement lido = ler("01/12/2026;-1,00\n01/12/2026;-1,00;a;b\n01/12/2026;-1,00;c;;\n");

        assertThat(descricoes(lido)).containsExactly("c");
        assertThat(lido.errors()).containsExactly(erro(2, Code.MISSING_COLUMN), erro(3, Code.EXTRA_COLUMN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"31/02/2026", "1/12/2026", "01/12/26", "2026-12-01", "01/13/2026", "01/12/2026 10:00", "",
            "01/12/0000"})
    void nao_deve_aceitar_data_fora_do_formato_informado(String data) {
        // prova: data estrita no formato da pessoa · mata: resolução leniente; tentar outros formatos; ano de dois
        // dígitos
        Statement lido = ler(data + ";-1,00;x\n");

        assertThat(lido.items()).isEmpty();
        assertThat(lido.errors()).containsExactly(erro(2, Code.INVALID_DATE));
    }

    @Test
    void deve_dar_o_dia_escrito_no_fuso_da_pessoa() {
        // prova: o dia não muda com o fuso, inclusive nos extremos · mata: meio-dia UTC; fuso da máquina
        StatementContext kiritimati = new StatementContext(CONTA, BRL, ZoneId.of("Pacific/Kiritimati"), PADRAO);

        Statement lido = leitor.parse(csv("01/12/2026;-12,50;Padaria Sao Joao\n"), kiritimati);

        assertThat(lido.items().getFirst().bookedAt()).isEqualTo(Instant.parse("2026-11-30T22:00:00Z"));
        assertThat(ids(lido)).containsExactly(PRIMEIRA);
    }

    @Test
    void deve_distinguir_linhas_iguais_pela_posicao_e_repetir_os_ids_em_periodos_sobrepostos() {
        // prova: dois cafés são duas transações; reenviar não cria nenhuma (5.2) · mata: id sem posição; posição =
        // número da linha; posição contada por arquivo inteiro
        String cafe = "01/12/2026;-12,50;Padaria Sao Joao\n";
        String outra = "02/12/2026;-9,00;Livraria\n";

        Statement primeiro = ler("30/11/2026;-1,00;antes\n" + cafe + cafe + outra);
        Statement segundo = ler(outra + "03/12/2026;-1,00;depois\n" + cafe + cafe);

        assertThat(ids(primeiro)).doesNotHaveDuplicates().contains(PRIMEIRA, SEGUNDA);
        assertThat(ids(segundo)).contains(PRIMEIRA, SEGUNDA, ids(primeiro).getLast()).doesNotHaveDuplicates();
        assertThat(ids(ler(cafe + cafe))).containsExactly(PRIMEIRA, SEGUNDA);
    }

    @Test
    void deve_ignorar_caixa_acento_e_espacos_no_id_e_contar_cada_parte_da_chave() {
        // prova: ADR-0002 4.1, o mesmo lançamento reexportado dá o mesmo id, e valores diferentes, ids diferentes
        // · mata: descrição crua no hash; conta, dia, valor, sentido ou descrição fora dele
        List<String> variantes = List.of("PADARIA SÃO JOÃO", "padaria sao joao", "Padaria \u00a0 São   João",
                "\"Padaria\nSão João\"");
        for (String descricao : variantes) {
            assertThat(ids(ler("01/12/2026;-12,50;" + descricao + "\n"))).as(descricao).containsExactly(PRIMEIRA);
        }
        for (String diferente : List.of("02/12/2026;-12,50;Padaria Sao Joao", "01/12/2026;-12,51;Padaria Sao Joao",
                "01/12/2026;12,50;Padaria Sao Joao", "01/12/2026;-12,50;Padaria Sao Jose")) {
            assertThat(ids(ler(diferente + "\n"))).as(diferente).hasSize(1).doesNotContain(PRIMEIRA);
        }
        StatementContext outraConta = new StatementContext(UUID.randomUUID(), BRL, FUSO, PADRAO);
        assertThat(ids(leitor.parse(csv("01/12/2026;-12,50;Padaria Sao Joao\n"), outraConta)))
                .doesNotContain(PRIMEIRA);
    }

    @Test
    void deve_entregar_o_texto_limpo_e_cortado() {
        // prova: nada que o Postgres ou o cadastro manual recusem sai daqui · mata: U+0000 ou controle passando;
        // inversor de escrita; corte no meio do par; descrição vazia gravada
        Statement lido = ler("01/12/2026;-1,00;A\u0000B\u0001C\u202ED\n"
                + "01/12/2026;-1,00;" + "a".repeat(99) + "😀resto\n"
                + "01/12/2026;-1,00; \u0000 \u200B\n");

        assertThat(descricoes(lido)).containsExactly("A B C D", "a".repeat(99));
        assertThat(lido.errors()).containsExactly(erro(4, Code.MISSING_DESCRIPTION));
    }

    @Test
    void deve_respeitar_os_tetos_de_tamanho_linhas_e_linha() {
        // prova: 20 000 registros, 4 096 por linha, 5 MiB · mata: corte silencioso; linha longa derrubando o arquivo
        String linha = "01/12/2026;-1,00;x\n";
        String longa = "01/12/2026;-1,00;" + "y".repeat(4_096) + "\n";

        assertThat(ler(linha.repeat(20_000)).items()).hasSize(20_000);
        recusa(() -> ler(linha.repeat(20_001)), Reason.TOO_MANY_LINES);

        Statement lido = ler(longa + linha + "01/12/2026;-1,00;" + "z".repeat(4_000) + "\n");
        assertThat(lido.items()).hasSize(2);
        assertThat(lido.errors()).containsExactly(erro(2, Code.LINE_TOO_LONG));

        String grande = CABECALHO + "\n".repeat(5 * 1024 * 1024);
        recusa(() -> parse(grande.getBytes(StandardCharsets.UTF_8), PADRAO), Reason.TOO_LARGE);
    }

    @Test
    void deve_exigir_o_layout() {
        // prova: nada é adivinhado · mata: layout padrão presumido; NullPointerException
        recusa(() -> leitor.parse(csv("01/12/2026;-1,00;x\n"), contexto()), Reason.MISSING_LAYOUT);
    }

    @Test
    void nao_deve_aceitar_layout_incoerente() {
        // prova: coluna começa em 1, cada papel na sua, até 50 linhas puladas · mata: índice zero; descrição na
        // coluna do valor; laço sem limite
        for (Runnable ruim : List.<Runnable>of(
                () -> montar(-1, 1, 3, new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(51, 1, 3, new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(0, 0, 3, new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(0, 1, 1, new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(0, 1, 3, new CsvLayout.Signed(3, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(0, 1, 3, new CsvLayout.Signed(51, CsvLayout.Sign.NEGATIVE_IS_DEBIT)),
                () -> montar(0, 1, 3, new CsvLayout.DebitCredit(2, 2)),
                () -> montar(0, 1, 3, new CsvLayout.DebitCredit(1, 2)))) {
            assertThatThrownBy(ruim::run).isInstanceOf(IllegalArgumentException.class);
        }
        montar(50, 1, 3, new CsvLayout.DebitCredit(2, 50));
    }

    private static CsvLayout montar(int pular, int data, int descricao, CsvLayout.Amounts valores) {
        return new CsvLayout(CsvLayout.Separator.SEMICOLON, pular, data, CsvLayout.DateFormat.DMY, descricao,
                CsvLayout.DecimalSeparator.COMMA, valores);
    }
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "JPY | 1.500 | 1500",
        "KWD | 1,005 | 1.005",
    })
    void deve_ler_o_valor_nas_casas_da_moeda(String moeda, String texto, String valor) {
        // prova: moeda sem centavos e de três casas · mata: duas casas fixas (muda o id do iene e estoura no dinar)
        StatementContext contexto = new StatementContext(CONTA, new CurrencyCode(moeda), FUSO, PADRAO);

        Statement lido = leitor.parse(csv("01/12/2026;-" + texto + ";x\n"), contexto);

        assertThat(lido.errors()).isEmpty();
        assertThat(lido.items().getFirst().amount()).isEqualTo(Money.of(valor, moeda));
        assertThat(ids(lido)).containsExactly(Leitura.id("csv",
                String.join("\0", CONTA.toString(), "2026-12-01", valor, "DEBIT", "x"), "1"));
    }
}
