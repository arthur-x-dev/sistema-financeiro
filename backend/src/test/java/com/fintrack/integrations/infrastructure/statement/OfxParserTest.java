package com.fintrack.integrations.infrastructure.statement;

import static com.fintrack.integrations.infrastructure.statement.Extratos.CONTA;
import static com.fintrack.integrations.infrastructure.statement.Extratos.CP1252;
import static com.fintrack.integrations.infrastructure.statement.Extratos.SGML;
import static com.fintrack.integrations.infrastructure.statement.Extratos.conta;
import static com.fintrack.integrations.infrastructure.statement.Extratos.contexto;
import static com.fintrack.integrations.infrastructure.statement.Extratos.descricoes;
import static com.fintrack.integrations.infrastructure.statement.Extratos.envelope;
import static com.fintrack.integrations.infrastructure.statement.Extratos.erro;
import static com.fintrack.integrations.infrastructure.statement.Extratos.extrato;
import static com.fintrack.integrations.infrastructure.statement.Extratos.ids;
import static com.fintrack.integrations.infrastructure.statement.Extratos.ler;
import static com.fintrack.integrations.infrastructure.statement.Extratos.linhaDe;
import static com.fintrack.integrations.infrastructure.statement.Extratos.ofx;
import static com.fintrack.integrations.infrastructure.statement.Extratos.recusa;
import static com.fintrack.integrations.infrastructure.statement.Extratos.trn;
import static com.fintrack.integrations.infrastructure.statement.Extratos.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.ExternalTransaction.Direction;
import com.fintrack.integrations.domain.port.InvalidPayloadException.Reason;
import com.fintrack.integrations.domain.statement.LineError.Code;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementParser;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0062: o leitor de OFX. Os extratos são inventados. */
class OfxParserTest {

    private static final String ID_DO_FIT_1 = "e48c193f124824ad8da7ca2a596d754d593855185a931b97d5bc02b7065f87b0";
    private static final String ID_DO_CARTAO = "c222846ab87cc6cc460c54ed31582ad66eee29d6ec8630701d9e7bb9be90da7f";
    private static final String ID_DA_REPETICAO = "7fc57a9fded1f93d8437fc0ceda9bbdb7e6aaa61a017ec644517b1163c57b238";

    private final StatementParser leitor = new OfxParser();

    private Statement parse(byte[] arquivo) {
        return leitor.parse(arquivo, contexto());
    }

    private Statement parse(String arquivo) {
        return parse(utf8(arquivo));
    }

    @Test
    void deve_ler_a_conta_corrente_em_sgml_sem_fechamento_de_campo() {
        // prova: forma 1.x, modelo único e id do ADR-0001 · mata: id sem separador ou só do FITID; ACCTID no
        // externalAccountId (vai no toString); status PENDING; valor com sinal
        Statement lido = ler(trn("test-fit-1") + trn("20261202100000[-3:BRT]", "1500.00", "test-fit-2", "Salario"));

        assertThat(lido.currency()).isEqualTo(new CurrencyCode("BRL"));
        assertThat(lido.errors()).isEmpty();
        assertThat(lido.items()).hasSize(2);
        ExternalTransaction primeira = lido.items().getFirst();
        assertThat(primeira.externalId()).isEqualTo(ID_DO_FIT_1);
        assertThat(primeira.externalAccountId()).isEqualTo(CONTA.toString());
        assertThat(primeira.amount()).isEqualTo(Money.of("12.50", "BRL"));
        assertThat(primeira.direction()).isEqualTo(Direction.DEBIT);
        assertThat(primeira.status()).isEqualTo(ExternalTransaction.Status.POSTED);
        assertThat(primeira.bookedAt()).isEqualTo(Instant.parse("2026-12-01T13:00:00Z"));
        assertThat(primeira.description()).isEqualTo("Padaria Exemplo");
        assertThat(primeira.merchantName()).isNull();
        assertThat(lido.items().getLast().direction()).isEqualTo(Direction.CREDIT);
        assertThat(lido.items().getLast().amount()).isEqualTo(Money.of("1500.00", "BRL"));
    }

    @Test
    void deve_dar_o_mesmo_resultado_em_xml_e_em_sgml_de_uma_linha_so() {
        // prova: forma 2.x, com declaração, instrução <?OFX?> e marcas fechadas; SGML sem quebra de linha
        // · mata: leitor por linha; `</CAMPO>` entrando no valor; teto de linha aplicado à linha física do OFX
        String transacoes = trn("test-fit-1") + trn("20261202", "-3,00", "test-fit-2", "Onibus");
        Statement sgml = ler(transacoes);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n"
                + "<?OFX OFXHEADER=\"200\" VERSION=\"211\" SECURITY=\"NONE\" NEWFILEUID=\"NONE\"?>\n"
                + conta(transacoes).replaceAll("(?m)^<([A-Z0-9]+)>([^\n]+)$", "<$1>$2</$1>");
        String longa = SGML + conta(transacoes + trn("test-fit-x").repeat(60)).replace("\n", "");

        assertThat(parse(xml)).isEqualTo(sgml);
        assertThat(parse(longa).items()).startsWith(sgml.items().toArray(ExternalTransaction[]::new));
    }

    @Test
    void deve_ler_o_cartao_sem_bankid() {
        // prova: CCSTMTRS/CCACCTFROM; o banco vazio entra no id · mata: só STMTRS; "null" no lugar do banco
        String cartao = "<OFX>\n<CREDITCARDMSGSRSV1>\n<CCSTMTTRNRS>\n<CCSTMTRS>\n<CURDEF>BRL\n<CCACCTFROM>\n"
                + "<ACCTID>test-cartao-1\n</CCACCTFROM>\n<BANKTRANLIST>\n" + trn("test-fit-1")
                + "</BANKTRANLIST>\n</CCSTMTRS>\n</CCSTMTTRNRS>\n</CREDITCARDMSGSRSV1>\n</OFX>\n";

        assertThat(ids(parse(SGML + cartao))).containsExactly(ID_DO_CARTAO);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "20261201                       | 2026-12-01T15:00:00Z",
        "20261201[-3:BRT]               | 2026-12-01T15:00:00Z",
        "20261201003000                 | 2026-12-01T03:30:00Z",
        "20261201003000.000             | 2026-12-01T03:30:00Z",
        "20261201003000[0:GMT]          | 2026-12-01T00:30:00Z",
        "20261201100000[-03:EST]        | 2026-12-01T13:00:00Z",
        "20261201100000.123[+5.75:NPT]  | 2026-12-01T04:15:00.123Z",
    })
    void deve_ler_o_instante_com_e_sem_hora_e_fuso(String data, String instante) {
        // prova: só a data é meio-dia da pessoa; hora sem fuso é a hora da pessoa; o número do fuso vale, o nome não
        // · mata: meia-noite (muda de dia com o fuso); GMT como padrão; fuso ignorado; fuso da máquina (Kathmandu)
        assertThat(ler(trn(data, "-1.00", "test-fit-1", "x")).items().getFirst().bookedAt())
                .isEqualTo(Instant.parse(instante));
    }

    @ParameterizedTest
    @ValueSource(strings = {"20260231", "20261301", "2026120", "hoje", "20261201250000", "20261201[99:X]",
            "20261201100000[-3:BRT]lixo", "",
            "20261201[BRT]", "20261201[]", "20261201[1e1]", "20261201[-3", "20261201[-3][-3]"})
    void nao_deve_aceitar_data_impossivel(String data) {
        // prova: erro de linha, e o resto do arquivo entra · mata: resolução leniente (31/02 vira março); exceção
        // que derruba o arquivo
        byte[] arquivo = ofx(trn("test-fit-1") + trn(data, "-1.00", "test-fit-2", "x") + trn("test-fit-3"));

        Statement lido = parse(arquivo);

        assertThat(lido.items()).hasSize(2);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 2), Code.INVALID_DATE));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "-12,50     | 12.50 | DEBIT",
        "+7         | 7.00  | CREDIT",
        "-0.5       | 0.50  | DEBIT",
        "-10.0000   | 10.00 | DEBIT",
    })
    void deve_ler_o_valor_com_virgula_ou_ponto(String texto, String valor, Direction sentido) {
        // prova: os dois separadores do padrão, e zeros além dos centavos · mata: só ponto; 10.0000 recusado
        ExternalTransaction lida = ler(trn("20261201", texto, "test-fit-1", "x")).items().getFirst();

        assertThat(lida.amount()).isEqualTo(Money.of(valor, "BRL"));
        assertThat(lida.direction()).isEqualTo(sentido);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "1.234,56             | INVALID_AMOUNT",
        "1,234.56             | INVALID_AMOUNT",
        "1.234                | INVALID_AMOUNT",
        "10.005               | INVALID_AMOUNT",
        "1e3                  | INVALID_AMOUNT",
        "R$ 1,00              | INVALID_AMOUNT",
        "9999999999999999.00  | INVALID_AMOUNT",
        "abc                  | INVALID_AMOUNT",
        "0.00                 | ZERO_AMOUNT",
        "-0                   | ZERO_AMOUNT",
    })
    void nao_deve_adivinhar_valor_ambiguo_nem_arredondar(String texto, Code codigo) {
        // prova: milhar não existe no OFX; nada é arredondado; 16 dígitos não cabem no numeric(19,4)
        // · mata: replace(",", ".") sobre tudo; BigDecimal direto (1e3); HALF_EVEN; zero virando exceção
        Statement lido = ler(trn("20261201", texto, "test-fit-1", "x"));

        assertThat(lido.items()).isEmpty();
        assertThat(lido.errors()).extracting("code").containsExactly(codigo);
    }

    @Test
    void deve_decidir_o_sentido_pelo_sinal_e_nao_pelo_trntype() {
        // prova: TRNTYPE errado é comum · mata: sentido pelo TRNTYPE
        String debito = trn("20261201", "-1.00", "test-fit-1", "x").replace("<TRNTYPE>OTHER", "<TRNTYPE>CREDIT");
        String credito = trn("20261201", "1.00", "test-fit-2", "x").replace("<TRNTYPE>OTHER", "<TRNTYPE>DEBIT");

        assertThat(ler(debito + credito).items()).extracting(ExternalTransaction::direction)
                .containsExactly(Direction.DEBIT, Direction.CREDIT);
    }

    static byte[] declarado(String cabecalho, String memo, Charset bytes) {
        return (cabecalho + conta(trn("20261201", "-1.00", "test-fit-1", memo))).getBytes(bytes);
    }

    @Test
    void deve_ler_o_texto_na_codificacao_dos_bytes_mesmo_contra_a_declarada() {
        // prova: UTF-8 válido é UTF-8, o resto é windows-1252 · mata: confiar no cabeçalho; ler em ISO-8859-1 (o
        // travessão 0x96 vira controle); charset da máquina
        String memo = "Pão de Açúcar – 2 € ";
        String limpo = "Pão de Açúcar – 2 €";
        String utf = SGML.replace("ENCODING:USASCII\nCHARSET:1252", "ENCODING:UTF-8\nCHARSET:NONE");
        String xml1252 = "<?xml version=\"1.0\" encoding=\"windows-1252\"?>\n";
        String xmlUtf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";

        for (String cabecalho : List.of(SGML, utf, xml1252, xmlUtf)) {
            for (Charset bytes : List.of(CP1252, StandardCharsets.UTF_8)) {
                assertThat(descricoes(parse(declarado(cabecalho, memo, bytes)))).as(cabecalho + bytes)
                        .containsExactly(limpo);
            }
        }
    }

    @Test
    void deve_descartar_o_bom() {
        // prova: BOM UTF-8 antes do cabeçalho · mata: BOM tomado por lixo, e o arquivo recusado ou não reconhecido
        ByteArrayOutputStream comBom = new ByteArrayOutputStream();
        comBom.writeBytes(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        comBom.writeBytes(ofx(trn("test-fit-1")));

        assertThat(leitor.recognizes(comBom.toByteArray())).isTrue();
        assertThat(ids(parse(comBom.toByteArray()))).containsExactly(ID_DO_FIT_1);
    }

    @Test
    void deve_reconhecer_ofx_pelo_conteudo() {
        // prova: o formato sai do conteúdo · mata: exigir OFXHEADER (o XML não o tem); aceitar qualquer texto
        assertThat(leitor.recognizes(ofx(""))).isTrue();
        assertThat(leitor.recognizes(utf8(conta("")))).isTrue();
        assertThat(leitor.recognizes(utf8("<?xml version=\"1.0\"?>\n<?OFX OFXHEADER=\"200\"?>\n<OFX></OFX>"))).isTrue();
        assertThat(leitor.recognizes(utf8(Extratos.CABECALHO + "01/12/2026;-1,00;OFX\n"))).isFalse();
        assertThat(leitor.recognizes(new byte[0])).isFalse();
        assertThat(new CsvParser().recognizes(ofx(""))).isFalse();
        assertThat(new CsvParser().recognizes(utf8(Extratos.CABECALHO))).isTrue();
    }

    @Test
    void deve_montar_a_descricao_de_memo_e_name() {
        // prova: MEMO é a descrição, NAME (ou PAYEE/NAME) é o estabelecimento; sem MEMO, o NAME descreve
        // · mata: NAME no lugar do MEMO; NAME perdido; concatenação
        String ambos = trn("test-fit-1").replace("<MEMO>", "<NAME>Loja Exemplo\n<MEMO>");
        String soNome = trn("20261201", "-1.00", "test-fit-2", null).replace("</STMTTRN>",
                "<PAYEE>\n<NAME>Mercado Exemplo\n<CITY>x\n</PAYEE>\n</STMTTRN>");
        byte[] arquivo = ofx(ambos + soNome + trn("20261201", "-1.00", "test-fit-3", null));

        Statement lido = parse(arquivo);

        assertThat(lido.items()).extracting(ExternalTransaction::description, ExternalTransaction::merchantName)
                .containsExactly(tuple("Padaria Exemplo", "Loja Exemplo"),
                        tuple("Mercado Exemplo", "Mercado Exemplo"));
        assertThat(lido.errors())
                .containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 3), Code.MISSING_DESCRIPTION));
    }

    @Test
    void nao_deve_tomar_a_conta_de_destino_pela_do_extrato() {
        // prova: BANKACCTTO dentro da transação não muda o id · mata: último BANKID/ACCTID visto
        String comDestino = trn("test-fit-1").replace("</STMTTRN>",
                "<BANKACCTTO>\n<BANKID>9999\n<ACCTID>test-outra\n<ACCTTYPE>CHECKING\n</BANKACCTTO>\n</STMTTRN>");

        assertThat(ids(ler(comDestino + trn("test-fit-1b")))).first().isEqualTo(ID_DO_FIT_1);
        assertThat(ids(ler(comDestino + trn("test-fit-1b"))))
                .isEqualTo(ids(ler(trn("test-fit-1") + trn("test-fit-1b"))));
    }

    @Test
    void deve_recusar_a_linha_sem_fitid() {
        // prova: sem FITID não há o id do ADR-0001 · mata: hash com vazio (duas sem FITID virariam uma)
        byte[] arquivo = ofx(trn(null) + trn("test-fit-1") + trn(" "));

        Statement lido = parse(arquivo);

        assertThat(ids(lido)).containsExactly(ID_DO_FIT_1);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 1), Code.MISSING_ID),
                erro(linhaDe(arquivo, "<STMTTRN>", 3), Code.MISSING_ID));
    }

    @Test
    void deve_distinguir_o_fitid_repetido_com_outro_conteudo_e_recusar_o_identico() {
        // prova: o IOF com o FITID da compra não some; a cópia idêntica vira aviso · mata: hash só do FITID
        // (a segunda some na chave única); cópia idêntica gravada duas vezes; ordem contada na linha recusada
        String iof = trn("20261201100000[-3:BRT]", "-0.80", "test-fit-1", "IOF Exemplo");
        byte[] arquivo = ofx(trn("test-fit-1") + trn("test-fit-1") + iof);

        Statement lido = parse(arquivo);

        assertThat(ids(lido)).containsExactly(ID_DO_FIT_1, ID_DA_REPETICAO);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 2), Code.REPEATED_ID));
    }

    @Test
    void deve_dar_os_mesmos_ids_em_arquivos_com_periodos_sobrepostos() {
        // prova: o id não depende do resto do arquivo · mata: posição no arquivo, data do período ou nome no hash
        List<String> primeiro = ids(ler(trn("test-fit-1") + trn("test-fit-2")));
        List<String> segundo = ids(ler(trn("test-fit-2") + trn("test-fit-3")));

        assertThat(segundo.getFirst()).isEqualTo(primeiro.getLast());
        assertThat(primeiro).doesNotHaveDuplicates();
        assertThat(ids(ler(trn("test-fit-1") + trn("test-fit-2")))).isEqualTo(primeiro);
    }

    @Test
    void deve_separar_banco_conta_e_fitid_no_id() {
        // prova: concatenação não ambígua, e cada um dos três conta · mata: concatenar sem separador; ignorar o banco
        List<String> vistos = new ArrayList<>();
        for (String[] c : new String[][] {{"12", "3", "4"}, {"1", "23", "4"}, {"12", "34", ""}, {"99", "3", "4"}}) {
            vistos.addAll(ids(parse(SGML + envelope(extrato(c[0], c[1], "BRL",
                    trn(c[2].isEmpty() ? "5" : c[2]))))));
        }

        assertThat(vistos).hasSize(4).doesNotHaveDuplicates();
    }

    @Test
    void deve_juntar_os_extratos_da_mesma_conta_e_recusar_contas_diferentes() {
        // prova: o pedido tem uma conta só · mata: ler só o primeiro extrato; misturar contas numa só
        String um = extrato("0000", "test-0001", "BRL", trn("test-fit-1"));
        String mesmo = extrato("0000", "test-0001", "BRL", trn("test-fit-2"));
        String outro = extrato("0000", "test-0002", "BRL", trn("test-fit-2"));
        String outraMoeda = extrato("0000", "test-0001", "USD", trn("test-fit-2"));

        assertThat(parse(SGML + envelope(um + mesmo)).items()).hasSize(2);
        recusa(() -> parse(SGML + envelope(um + outro)), Reason.MULTIPLE_ACCOUNTS);
        recusa(() -> parse(SGML + envelope(um + outraMoeda)), Reason.MULTIPLE_ACCOUNTS);
    }

    @Test
    void deve_devolver_a_moeda_do_arquivo_e_recusar_a_ausente_ou_invalida() {
        // prova: quem compara com a conta é a M-0071 · mata: BRL presumido; moeda da conta no lugar da do arquivo
        Statement dolar = parse(SGML + envelope(extrato("0000", "test-0001", "USD", trn("test-fit-1"))));

        assertThat(dolar.currency()).isEqualTo(new CurrencyCode("USD"));
        assertThat(dolar.items().getFirst().amount()).isEqualTo(Money.of("12.50", "USD"));
        for (String ruim : List.of("", "XXX", "REAL")) {
            recusa(() -> parse(SGML + envelope(extrato("0000", "test-0001", ruim, trn("test-fit-1")))),
                    Reason.INVALID_CURRENCY);
        }
        recusa(() -> parse(SGML + conta(trn("test-fit-1")).replace("<CURDEF>BRL\n", "")), Reason.INVALID_CURRENCY);
    }

    @Test
    void nao_deve_somar_valor_em_outra_moeda() {
        // prova: CURRENCY diz que o TRNAMT está em outra moeda; ORIGCURRENCY, que já foi convertido
        // · mata: dólar somado como real; recusar também a compra convertida
        String emDolar = trn("test-fit-1").replace("</STMTTRN>",
                "<CURRENCY>\n<CURRATE>5.00\n<CURSYM>USD\n</CURRENCY>\n</STMTTRN>");
        String convertida = trn("test-fit-2").replace("</STMTTRN>",
                "<ORIGCURRENCY>\n<CURRATE>5.00\n<CURSYM>USD\n</ORIGCURRENCY>\n</STMTTRN>");
        byte[] arquivo = ofx(emDolar + convertida);

        Statement lido = parse(arquivo);

        assertThat(lido.items()).hasSize(1);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 1), Code.FOREIGN_CURRENCY));
    }

    @Test
    void nao_deve_aceitar_dtd_nem_entidade_declarada() {
        // prova: entidade externa e expansão nem começam · mata: ignorar o DOCTYPE e seguir; analisador XML com DTD
        String externa = "<?xml version=\"1.0\"?>\n<!DOCTYPE OFX [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>\n"
                + conta(trn("20261201", "-1.00", "test-fit-1", "&x;"));
        String bomba = "<?xml version=\"1.0\"?>\n<!DOCTYPE OFX [<!ENTITY a \"aaaaaaaaaa\">"
                + "<!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\">]>\n"
                + conta(trn("20261201", "-1.00", "test-fit-1", "&b;"));

        recusa(() -> parse(externa), Reason.FORBIDDEN_MARKUP);
        recusa(() -> parse(bomba), Reason.FORBIDDEN_MARKUP);
        recusa(() -> parse(SGML + conta("<!ENTITY a \"b\">\n")), Reason.FORBIDDEN_MARKUP);
    }

    @Test
    void deve_decodificar_so_as_entidades_fixas_uma_vez() {
        // prova: as cinco do XML e as numéricas; o resto é texto · mata: decodificar duas vezes (&amp;lt; vira <);
        // exceção na desconhecida; CDATA lido como marca
        List<String> memos = List.of("A &amp; B", "&lt;x&gt; &quot;y&quot; &apos;z&apos;", "caf&#233; &#x41;",
                "&amp;lt; &nbsp; & sozinho &#999999999; &#;", "<![CDATA[C <STMTTRN> &amp; D]]>");
        StringBuilder transacoes = new StringBuilder();
        for (int i = 0; i < memos.size(); i++) {
            transacoes.append(trn("20261201", "-1.00", "test-fit-" + i, memos.get(i)));
        }

        Statement lido = ler(transacoes.toString());

        assertThat(lido.errors()).isEmpty();
        assertThat(descricoes(lido)).containsExactly("A & B", "<x> \"y\" 'z'", "café A",
                "&lt; &nbsp; & sozinho &#999999999; &#;", "C <STMTTRN> &amp; D");
    }

    @Test
    void deve_ignorar_agregado_desconhecido_por_mais_fundo_que_seja() {
        // prova: profundidade não derruba a leitura · mata: descida recursiva (StackOverflowError)
        String fundo = "<X>".repeat(100_000) + "</X>".repeat(100_000) + "\n";

        assertThat(ids(ler(fundo + trn("test-fit-1")))).containsExactly(ID_DO_FIT_1);
        assertThat(ids(ler("<X>".repeat(100_000) + "\n" + trn("test-fit-1")))).containsExactly(ID_DO_FIT_1);
    }

    @Test
    void deve_recusar_o_arquivo_cortado_alheio_ou_sem_conta() {
        // prova: download pela metade não vira importação parcial · mata: aceitar sem </OFX>; extrato vazio para
        // texto qualquer; id com conta vazia
        String inteiro = SGML + conta(trn("test-fit-1") + trn("test-fit-2"));

        recusa(() -> parse(inteiro.substring(0, inteiro.indexOf("</OFX>"))), Reason.TRUNCATED);
        recusa(() -> parse(inteiro.substring(0, inteiro.lastIndexOf("<TRNAMT>"))), Reason.TRUNCATED);
        recusa(() -> parse("um texto qualquer"), Reason.UNRECOGNIZED_FORMAT);
        recusa(() -> parse(new byte[0]), Reason.UNRECOGNIZED_FORMAT);
        recusa(() -> parse(SGML + envelope("")), Reason.UNRECOGNIZED_FORMAT);
        recusa(() -> parse(SGML + conta(trn("test-fit-1")).replace("<ACCTID>test-0001\n", "")),
                Reason.MISSING_ACCOUNT);
    }

    @Test
    void deve_aceitar_o_extrato_sem_movimento() {
        // prova: período sem lançamento não é erro · mata: lista vazia tratada como formato desconhecido
        Statement lido = ler("");

        assertThat(lido.items()).isEmpty();
        assertThat(lido.errors()).isEmpty();
        assertThat(lido.currency()).isEqualTo(new CurrencyCode("BRL"));
    }

    @Test
    void deve_respeitar_o_teto_de_tamanho() {
        // prova: 5 MiB entram, um byte a mais não · mata: teto ausente; `>=`; MB decimal
        byte[] base = ofx(trn("test-fit-1"));
        byte[] limite = Arrays.copyOf(base, 5 * 1024 * 1024);
        Arrays.fill(limite, base.length, limite.length, (byte) '\n');
        byte[] acima = Arrays.copyOf(limite, limite.length + 1);
        acima[limite.length] = '\n';

        assertThat(parse(limite).items()).hasSize(1);
        recusa(() -> parse(acima), Reason.TOO_LARGE);
    }

    @Test
    void deve_respeitar_o_teto_de_transacoes() {
        // prova: 20 000 entram, a 20 001ª recusa o arquivo · mata: corte silencioso; contar linhas físicas
        StringBuilder muitas = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            muitas.append("<STMTTRN><DTPOSTED>20261201<TRNAMT>-1<FITID>").append(i).append("<MEMO>x</STMTTRN>\n");
        }

        assertThat(ler(muitas.toString()).items()).hasSize(20_000);
        recusa(() -> ler(muitas + trn("test-fit-a-mais")), Reason.TOO_MANY_LINES);
    }

    @Test
    void deve_recusar_so_a_transacao_grande_demais() {
        // prova: 4 096 por transação · mata: teto ausente; arquivo inteiro derrubado
        byte[] arquivo = ofx(trn("20261201", "-1.00", "test-fit-9", "x".repeat(4_096)) + trn("test-fit-1")
                + trn("20261201", "-1.00", "test-fit-2", "y".repeat(3_500)));

        Statement lido = parse(arquivo);

        assertThat(lido.items()).hasSize(2);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 1), Code.LINE_TOO_LONG));
    }

    @Test
    void deve_entregar_o_texto_limpo_e_cortado() {
        // prova: nada que o Postgres ou o cadastro manual recusem chega à M-0066 · mata: U+0000 ou controle
        // passando; inversor de escrita; corte no meio do par; descrição só de controle gravada vazia
        String sujo = "  A\u0000B\tC&#0;D&#x202E;E&#xD800;F\u0085G  ";
        String longo = "a".repeat(99) + "😀resto";
        byte[] arquivo = ofx(trn("20261201", "-1.00", "test-fit-1", sujo)
                + trn("20261201", "-1.00", "test-fit-2", longo)
                        .replace("<MEMO>", "<NAME>" + "n".repeat(150) + "\n<MEMO>")
                + trn("20261201", "-1.00", "test-fit-3", "&#0;\t\u0001 \u200B"));

        Statement lido = parse(arquivo);

        assertThat(descricoes(lido)).containsExactly("A B C D E F G", "a".repeat(99));
        assertThat(lido.items().getLast().merchantName()).isEqualTo("n".repeat(100));
        assertThat(lido.errors())
                .containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 3), Code.MISSING_DESCRIPTION));
    }
    @Test
    void deve_dar_outro_id_quando_a_repeticao_muda_so_a_data_ou_so_o_estabelecimento() {
        // prova: «outro conteúdo» é data, valor e textos · mata: conteúdo comparado sem a data ou sem o NAME
        String compra = trn("test-fit-1");
        String outroDia = compra.replace("<DTPOSTED>20261201", "<DTPOSTED>20261202");
        String outraLoja = compra.replace("<MEMO>", "<NAME>Loja Exemplo\n<MEMO>");

        Statement lido = ler(compra + outroDia + outraLoja);

        assertThat(lido.errors()).isEmpty();
        assertThat(ids(lido)).hasSize(3).doesNotHaveDuplicates().startsWith(ID_DO_FIT_1);
    }

    @Test
    void deve_reconhecer_ofx_depois_de_comentario() {
        // prova: comentário antes da raiz não muda o formato · mata: só pular a declaração <?
        assertThat(leitor.recognizes(utf8("<?xml version=\"1.0\"?>\n<!-- exemplo -->\n" + conta("")))).isTrue();
        assertThat(leitor.recognizes(utf8("<!-- sem fim " + conta("")))).isFalse();
        assertThat(leitor.recognizes(utf8("<? sem fim " + conta("")))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"<?", "<!--", "<![CDATA["})
    void deve_tomar_por_cortado_o_arquivo_com_trecho_sem_fim(String abertura) {
        // prova: o </OFX> engolido por instrução, comentário ou CDATA não fecha o arquivo · mata: seguir lendo depois
        // da abertura sem par
        recusa(() -> parse(SGML + conta(trn("test-fit-1") + abertura + " x\n")), Reason.TRUNCATED);
    }

    @Test
    void nao_deve_repetir_id_no_mesmo_extrato() {
        // prova: o id é a chave de deduplicação; o separador e o surrogate vindos do arquivo não podem imitar outro
        // · mata: FITID com U+0000 colidindo com o número de ordem; surrogate solto virando «?» no hash
        String compra = trn("test-fit-1");
        String iof = trn("20261201", "-0.80", "test-fit-1", "IOF Exemplo");

        assertThat(ids(ler(compra + iof + trn("test-fit-1&#0;2")))).doesNotHaveDuplicates();
        assertThat(ids(ler(trn("test-fit-&#xD800;") + trn("test-fit-?")))).doesNotHaveDuplicates();
    }

    /** Um extrato com uma transação, com os três campos que formam o id. Nulo omite o BANKID. */
    private byte[] identificado(String banco, String conta, String fitid) {
        String arquivo = SGML + envelope(extrato("test-banco", "test-conta", "BRL", trn("test-fitid")));
        arquivo = banco == null ? arquivo.replace("<BANKID>test-banco\n", "") : arquivo.replace("test-banco", banco);
        return utf8(arquivo.replace("test-conta", conta).replace("test-fitid", fitid));
    }

    /** O campo do id vindo com o valor: a conta recusada derruba o arquivo, e o FITID só a linha. */
    private void naoServe(String campo, String valor) {
        byte[] arquivo = identificado(campo.equals("BANKID") ? valor : "1", campo.equals("ACCTID") ? valor : "2",
                campo.equals("FITID") ? valor : "3");
        if (campo.equals("FITID")) {
            Statement lido = parse(arquivo);
            assertThat(lido.items()).as(valor).isEmpty();
            assertThat(lido.errors()).as(valor).extracting("code").containsExactly(Code.MISSING_ID);
        } else {
            recusa(() -> parse(arquivo), Reason.MISSING_ACCOUNT);
        }
    }

    private void serve(String campo, String valor) {
        byte[] arquivo = identificado(campo.equals("BANKID") ? valor : "1", campo.equals("ACCTID") ? valor : "2",
                campo.equals("FITID") ? valor : "3");

        assertThat(parse(arquivo).items()).as(valor).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BANKID", "ACCTID", "FITID"})
    void deve_aceitar_255_caracteres_no_campo_do_id_e_recusar_256(String campo) {
        // prova: decisão 16, o teto conta o texto já decodificado · mata: teto de 254 ou 256; medir antes das
        // entidades
        serve(campo, "9".repeat(255));
        serve(campo, "&amp;".repeat(255));
        naoServe(campo, "9".repeat(256));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BANKID", "ACCTID", "FITID"})
    void nao_deve_aceitar_controle_nem_surrogate_solto_no_campo_do_id(String campo) {
        // prova: decisão 16, literal ou por entidade, no meio, na borda ou sozinho · mata: controle aparado como
        // espaço; conferir antes das entidades; só o U+0000; surrogate sem conferir
        for (String valor : List.of("a\u0001b", "a\u0000", "\u007F", "a\u0085b", "a\tb", "a&#9;", "&#10;a", "&#13;",
                "a&#0;b", "a&#x85;", "a&#xD800;", "&#xDC00;a", "&#xDE00;&#xD83D;")) {
            naoServe(campo, valor);
        }
        serve(campo, "a&#xD83D;&#xDE00;");
        serve(campo, "a\uD83D\uDE00");
    }

    @Test
    void deve_valer_o_banco_ausente_ou_vazio_e_recusar_o_que_so_tem_controle() {
        // prova: decisão 16, «BANKID ausente continua valendo» · mata: BANKID inválido tratado como ausente
        assertThat(ids(parse(identificado(null, "2", "3")))).isEqualTo(ids(parse(identificado(" \t", "2", "3"))));
        naoServe("BANKID", "\u0001");
        naoServe("BANKID", "&#32;&#9;");
    }

    @ParameterizedTest
    @ValueSource(strings = {"BANKID", "ACCTID", "FITID"})
    void deve_julgar_o_primeiro_quando_o_campo_do_id_se_repete(String campo) {
        // prova: vale a primeira ocorrência, válida ou não · mata: a segunda substituindo a primeira
        String marca = "\n<" + campo + ">";

        naoServe(campo, "a&#9;" + marca + "b");
        byte[] arquivo = identificado(campo.equals("BANKID") ? "1" + marca + "a&#9;" : "1",
                campo.equals("ACCTID") ? "2" + marca + "a&#9;" : "2",
                campo.equals("FITID") ? "3" + marca + "a&#9;" : "3");
        assertThat(ids(parse(arquivo))).isEqualTo(ids(parse(identificado("1", "2", "3"))));
    }

    @Test
    void deve_comparar_a_repeticao_campo_a_campo() {
        // prova: cada campo conta sozinho, e texto não passa de um para o outro · mata: chave sem o valor, o sinal ou
        // a descrição; campos juntados sem separador; nome ausente igual ao nome que é a descrição
        String base = trn("20261201", "-1.00", "test-fit-1", "a b\n<NAME>c");
        List<String> outras = List.of(
                trn("20261201", "-2.00", "test-fit-1", "a b\n<NAME>c"),
                trn("20261201", "1.00", "test-fit-1", "a b\n<NAME>c"),
                trn("20261201", "-1.00", "test-fit-1", "a\n<NAME>c"),
                trn("20261201", "-1.00", "test-fit-1", "a\n<NAME>b c"),
                trn("20261201", "-1.00", "test-fit-1", "a bc"),
                trn("20261201", "-1.00", "test-fit-1", "a b"),
                trn("20261201", "-1.00", "test-fit-1", "c"),
                trn("20261201", "-1.00", "test-fit-1", null).replace("</STMTTRN>", "<NAME>c\n</STMTTRN>"));

        Statement lido = ler(base + String.join("", outras));

        assertThat(lido.errors()).isEmpty();
        assertThat(ids(lido)).hasSize(outras.size() + 1).doesNotHaveDuplicates();
    }

    @Test
    void deve_tomar_por_identico_o_mesmo_instante_escrito_em_outro_fuso() {
        // prova: compara-se o que se entrega, não o texto do arquivo · mata: chave com o DTPOSTED ou o TRNAMT crus
        byte[] arquivo = ofx(trn("20261201100000[-3:BRT]", "-1.00", "test-fit-1", "x")
                + trn("20261201130000[0:GMT]", "-1,0", "test-fit-1", "x"));

        Statement lido = parse(arquivo);

        assertThat(lido.items()).hasSize(1);
        assertThat(lido.errors()).containsExactly(erro(linhaDe(arquivo, "<STMTTRN>", 2), Code.REPEATED_ID));
    }
}
