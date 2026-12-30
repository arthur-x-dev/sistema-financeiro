package com.fintrack.integrations.infrastructure.statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.statement.CsvLayout;
import com.fintrack.integrations.domain.statement.LineError;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementContext;
import com.fintrack.shared.money.CurrencyCode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/**
 * Extratos inventados, na forma em que os bancos brasileiros costumam exportar: nenhum é documento de banco nem tem
 * dado de pessoa.
 */
final class Extratos {

    static final UUID CONTA = UUID.fromString("00000000-0000-4000-8000-000000000062");
    static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    static final CurrencyCode BRL = new CurrencyCode("BRL");
    static final Charset CP1252 = Charset.forName("windows-1252");

    /** Data, valor com sinal e descrição, com cabeçalho, ponto e vírgula e formato brasileiro. */
    static final CsvLayout PADRAO = new CsvLayout(CsvLayout.Separator.SEMICOLON, 1, 1, CsvLayout.DateFormat.DMY, 3,
            CsvLayout.DecimalSeparator.COMMA,
            new CsvLayout.Signed(2, CsvLayout.Sign.NEGATIVE_IS_DEBIT));

    static final String CABECALHO = "Data;Valor;Descrição\n";

    static final String SGML = """
            OFXHEADER:100
            DATA:OFXSGML
            VERSION:102
            SECURITY:NONE
            ENCODING:USASCII
            CHARSET:1252
            COMPRESSION:NONE
            OLDFILEUID:NONE
            NEWFILEUID:NONE

            """;

    private Extratos() {
    }

    static StatementContext contexto() {
        return new StatementContext(CONTA, BRL, FUSO, null);
    }

    static StatementContext contexto(CsvLayout layout) {
        return new StatementContext(CONTA, BRL, FUSO, layout);
    }

    static byte[] utf8(String texto) {
        return texto.getBytes(StandardCharsets.UTF_8);
    }

    /** Uma transação SGML: agregado fechado, campos sem fechamento, um por linha. */
    static String trn(String data, String valor, String fitid, String memo) {
        return "<STMTTRN>\n<TRNTYPE>OTHER\n<DTPOSTED>" + data + "\n<TRNAMT>" + valor + "\n"
                + (fitid == null ? "" : "<FITID>" + fitid + "\n")
                + (memo == null ? "" : "<MEMO>" + memo + "\n") + "</STMTTRN>\n";
    }

    static String trn(String fitid) {
        return trn("20261201100000[-3:BRT]", "-12.50", fitid, "Padaria Exemplo");
    }

    static String extrato(String banco, String conta, String moeda, String transacoes) {
        return "<STMTTRNRS>\n<TRNUID>1\n<STATUS>\n<CODE>0\n<SEVERITY>INFO\n</STATUS>\n<STMTRS>\n<CURDEF>" + moeda
                + "\n<BANKACCTFROM>\n<BANKID>" + banco + "\n<ACCTID>" + conta
                + "\n<ACCTTYPE>CHECKING\n</BANKACCTFROM>\n<BANKTRANLIST>\n<DTSTART>20261201\n<DTEND>20261230\n"
                + transacoes + "</BANKTRANLIST>\n<LEDGERBAL>\n<BALAMT>100.00\n<DTASOF>20261230\n</LEDGERBAL>\n"
                + "</STMTRS>\n</STMTTRNRS>\n";
    }

    static String envelope(String corpo) {
        return "<OFX>\n<SIGNONMSGSRSV1>\n<SONRS>\n<STATUS>\n<CODE>0\n<SEVERITY>INFO\n</STATUS>\n"
                + "<DTSERVER>20261230120000\n<LANGUAGE>POR\n</SONRS>\n</SIGNONMSGSRSV1>\n<BANKMSGSRSV1>\n" + corpo
                + "</BANKMSGSRSV1>\n</OFX>\n";
    }

    static String conta(String transacoes) {
        return envelope(extrato("0000", "test-0001", "BRL", transacoes));
    }

    static byte[] ofx(String transacoes) {
        return utf8(SGML + conta(transacoes));
    }

    static byte[] csv(String linhas) {
        return utf8(CABECALHO + linhas);
    }

    static Statement ler(String transacoes) {
        return new OfxParser().parse(ofx(transacoes), contexto());
    }

    static List<String> ids(Statement extrato) {
        return extrato.items().stream().map(ExternalTransaction::externalId).toList();
    }

    static List<String> descricoes(Statement extrato) {
        return extrato.items().stream().map(ExternalTransaction::description).toList();
    }

    static LineError erro(int linha, LineError.Code codigo) {
        return new LineError(linha, codigo);
    }

    /** O arquivo inteiro é recusado, com o motivo e sem causa que leve trecho dele. */
    static void recusa(ThrowingCallable leitura, InvalidPayloadException.Reason motivo) {
        assertThatThrownBy(leitura).isInstanceOfSatisfying(InvalidPayloadException.class, e -> {
            assertThat(e.reason()).isEqualTo(motivo);
            assertThat(e).hasNoCause();
        });
    }

    /** A linha (1-based) em que o trecho aparece pela {@code n}-ésima vez. */
    static int linhaDe(byte[] arquivo, String trecho, int n) {
        String texto = new String(arquivo, StandardCharsets.UTF_8);
        int em = -1;
        for (int i = 0; i < n; i++) {
            em = texto.indexOf(trecho, em + 1);
        }
        assertThat(em).as(trecho).isNotNegative();
        return (int) texto.substring(0, em).chars().filter(c -> c == '\n').count() + 1;
    }
}
