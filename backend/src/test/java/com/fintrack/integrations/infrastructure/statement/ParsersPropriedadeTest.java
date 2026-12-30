package com.fintrack.integrations.infrastructure.statement;

import static com.fintrack.integrations.infrastructure.statement.Extratos.PADRAO;
import static com.fintrack.integrations.infrastructure.statement.Extratos.SGML;
import static com.fintrack.integrations.infrastructure.statement.Extratos.conta;
import static com.fintrack.integrations.infrastructure.statement.Extratos.contexto;
import static com.fintrack.integrations.infrastructure.statement.Extratos.csv;
import static com.fintrack.integrations.infrastructure.statement.Extratos.envelope;
import static com.fintrack.integrations.infrastructure.statement.Extratos.extrato;
import static com.fintrack.integrations.infrastructure.statement.Extratos.ofx;
import static com.fintrack.integrations.infrastructure.statement.Extratos.trn;
import static com.fintrack.integrations.infrastructure.statement.Extratos.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementParser;
import com.fintrack.shared.money.CurrencyCode;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * M-0062, ADR-0002 4.1: qualquer entrada termina em resultado ou {@code InvalidPayloadException}, em menos de 1 s; e
 * o dado do extrato não sai em log, exceção nem {@code toString()}.
 */
@Tag("propriedade")
class ParsersPropriedadeTest {

    private static final byte[] OFX = ofx(trn("test-fit-1") + trn("20261202", "1,00", "test-fit-2", "Pão &amp; Mel"));
    private static final byte[] CSV = csv("01/12/2026;-12,50;\"Pão; Mel\"\n02/12/2026;1.000,00;x\n");
    private static final List<String> PEDACOS = List.of("<", ">", "</", "\"", "\"\"", ";", "&", "&#", "\n", "\r",
            "<STMTTRN>", "</STMTTRN>", "</OFX>", "<STMTRS>", "<CURDEF>", "<!DOCTYPE", "<![CDATA[", "]]>", "<!--",
            "<?", "[", "-", ",", ".", "999999999999999999", "\u0000", "Ã");

    private record Mutacao(int posicao, int apagar, String enxerto) {
    }

    @Provide
    Arbitrary<List<Mutacao>> mutacoes() {
        Arbitrary<String> enxerto = Arbitraries.oneOf(Arbitraries.of(PEDACOS), Arbitraries.of(""),
                Arbitraries.strings().all().ofMaxLength(8));
        return Combinators.combine(Arbitraries.integers().between(0, 5_000), Arbitraries.integers().between(0, 80),
                enxerto).as(Mutacao::new).list().ofMinSize(1).ofMaxSize(6);
    }

    private static byte[] mutar(byte[] original, List<Mutacao> mutacoes) {
        byte[] atual = original;
        for (Mutacao m : mutacoes) {
            int em = atual.length == 0 ? 0 : m.posicao() % atual.length;
            ByteArrayOutputStream saida = new ByteArrayOutputStream();
            saida.write(atual, 0, em);
            saida.writeBytes(utf8(m.enxerto()));
            int resto = Math.min(atual.length, em + m.apagar());
            saida.write(atual, resto, atual.length - resto);
            atual = saida.toByteArray();
        }
        return atual;
    }

    private static void terminaBem(StatementParser leitor, byte[] arquivo) {
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            Statement lido;
            try {
                lido = leitor.parse(arquivo, contexto(PADRAO));
            } catch (InvalidPayloadException recusado) {
                assertThat(recusado.reason()).isNotNull();
                return;
            }
            assertThat(lido.items()).allSatisfy(t -> {
                assertThat(t.amount().amount()).isPositive();
                assertThat(t.externalId()).matches("[0-9a-f]{64}");
                assertThat(t.description()).isNotBlank().hasSizeLessThanOrEqualTo(100);
                assertThat(t.description().codePoints()).noneMatch(c -> Character.isISOControl(c)
                        || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
            });
            assertThat(lido.errors()).allSatisfy(e -> assertThat(e.line()).isPositive());
            assertThat(leitor.parse(arquivo, contexto(PADRAO))).isEqualTo(lido);
        });
    }

    @Property
    void deve_terminar_em_resultado_ou_recusa_com_ofx_mutado(@ForAll("mutacoes") List<Mutacao> mutacoes) {
        // prova: entrada quase válida não escapa · mata: índice fora, número ou data sem tratamento
        terminaBem(new OfxParser(), mutar(OFX, mutacoes));
    }

    @Property
    void deve_terminar_em_resultado_ou_recusa_com_csv_mutado(@ForAll("mutacoes") List<Mutacao> mutacoes) {
        // prova: idem · mata: coluna inexistente, aspas no fim, valor ou data sem tratamento
        terminaBem(new CsvParser(), mutar(CSV, mutacoes));
    }

    @Property
    void deve_terminar_em_resultado_ou_recusa_com_bytes_quaisquer(@ForAll byte[] bytes) {
        // prova: lixo binário, com e sem cara de OFX · mata: decodificador estrito sem tratamento
        ByteArrayOutputStream comCara = new ByteArrayOutputStream();
        comCara.writeBytes(utf8(SGML + "<OFX>"));
        comCara.writeBytes(bytes);

        terminaBem(new OfxParser(), bytes);
        terminaBem(new OfxParser(), comCara.toByteArray());
        terminaBem(new CsvParser(), bytes);
    }

    @Test
    void deve_terminar_logo_com_entrada_adversaria_do_tamanho_do_teto() {
        // prova: nenhuma leitura quadrática nem expressão regular que exploda · mata: busca do fechamento a cada marca
        // ou entidade; concatenação em laço; regex com repetição aninhada
        int quase = 5 * 1024 * 1024 - 2_000;
        for (String unidade : List.of("<", "<a", "&", "&#1", "<!--", "<![CDATA[", "<STMTTRN>", "[", "\n", "> ")) {
            byte[] arquivo = utf8(SGML + "<OFX>" + unidade.repeat(quase / unidade.length()));
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new OfxParser(), arquivo), unidade);
        }
        for (String unidade : List.of("&", "&#1", "[", ".")) {
            String lixo = unidade.repeat(quase / unidade.length());
            for (String campo : List.of(trn("20261201", lixo, "1", "x"), trn(lixo, "1", "1", "x"),
                    trn("20261201", "1", "1", lixo))) {
                byte[] arquivo = utf8(SGML + conta(campo));
                assertTimeoutPreemptively(Duration.ofSeconds(2),
                        () -> catchInvalido(new OfxParser(), arquivo), unidade);
            }
        }
        for (String unidade : List.of("\"", "\"\"", "\"\n\"", ";", "1.000", "a", " ")) {
            byte[] arquivo = utf8("Data;Valor;Descrição\n01/12/2026;" + unidade.repeat(quase / unidade.length()));
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new CsvParser(), arquivo), unidade);
        }
    }

    @Test
    void deve_terminar_logo_com_conta_enorme_e_muitas_transacoes() {
        // prova: o tempo não cresce com o produto da conta pelo número de transações · mata: a conta inteira relida no
        // id de cada transação, sem teto
        StringBuilder muitas = new StringBuilder();
        for (int i = 0; i < 10_000; i++) {
            muitas.append("<STMTTRN><DTPOSTED>20261201<TRNAMT>-1<FITID>").append(i).append("<MEMO>x</STMTTRN>\n");
        }
        byte[] arquivo = utf8(SGML + envelope(extrato("0000", "1".repeat(1_000_000), "BRL", muitas.toString())));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new OfxParser(), arquivo));
    }

    @Test
    void deve_terminar_logo_com_repeticoes_de_hash_igual_no_mesmo_fitid() {
        // prova: o tempo não cresce com o quadrado das repetições: «Aa» e «BB» têm o mesmo hashCode em Java
        // · mata: os conteúdos de um FITID num HashSet que degenera em busca linear
        StringBuilder muitas = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            muitas.append("<STMTTRN><DTPOSTED>20261201<TRNAMT>-1<FITID>f<MEMO>");
            for (int bit = 0; bit < 15; bit++) {
                muitas.append((i >> bit & 1) == 0 ? "Aa" : "BB");
            }
            muitas.append("</STMTTRN>\n");
        }
        byte[] arquivo = ofx(muitas.toString());

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new OfxParser(), arquivo));
    }

    @Test
    void deve_terminar_logo_com_valores_de_milhares_de_casas_zeradas() {
        // prova: o tempo não cresce com o quadrado das casas do valor · mata: stripTrailingZeros sobre a fração como
        // veio, que divide por dez um zero de cada vez
        String valor = "1." + "0".repeat(3_900);
        String transacao = "<STMTTRN><DTPOSTED>20261201<TRNAMT>" + valor + "<FITID>1<MEMO>x</STMTTRN>\n";
        String linha = "01/12/2026;" + valor.replace('.', ',') + ";x\n";
        int quase = 5 * 1024 * 1024 - 2_000;
        byte[] ofx = ofx(transacao.repeat(quase / transacao.length()));
        byte[] planilha = csv(linha.repeat(quase / linha.length()));

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new OfxParser(), ofx), "ofx");
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> catchInvalido(new CsvParser(), planilha), "csv");
    }

    /** A regra escrita sobre o número: cabe em 15 inteiros, e casa além das da moeda só se for zero. */
    private static BigDecimal peloNumero(boolean negativo, String inteiros, String fracao, CurrencyCode moeda) {
        BigDecimal lido = new BigDecimal(fracao == null ? inteiros : inteiros + "." + fracao);
        if (lido.compareTo(BigDecimal.ONE.movePointRight(15)) >= 0
                || lido.stripTrailingZeros().scale() > moeda.decimalPlaces()) {
            return null;
        }
        BigDecimal nasCasas = lido.setScale(moeda.decimalPlaces());
        return negativo ? nasCasas.negate() : nasCasas;
    }

    private static void igualAoNumero(boolean negativo, String inteiros, String fracao, String codigo) {
        CurrencyCode moeda = new CurrencyCode(codigo);
        BigDecimal esperado = peloNumero(negativo, inteiros, fracao, moeda);
        String caso = (negativo ? "-" : "") + inteiros + " . " + fracao + " " + codigo;
        if (esperado == null) {
            assertThatThrownBy(() -> Leitura.valor(negativo, inteiros, fracao, moeda)).as(caso)
                    .isInstanceOf(LinhaRecusada.class);
        } else {
            // equals, e não compareTo: a escala entra no id do CSV
            assertThat(Leitura.valor(negativo, inteiros, fracao, moeda)).as(caso).isEqualTo(esperado);
        }
    }

    @Provide
    Arbitrary<String> inteiros() {
        return Combinators.combine(Arbitraries.strings().withChars('0').ofMaxLength(20),
                Arbitraries.strings().withCharRange('0', '9').ofMinLength(1).ofMaxLength(18))
                .as((zeros, resto) -> zeros + resto);
    }

    @Provide
    Arbitrary<String> fracoes() {
        return Combinators.combine(Arbitraries.strings().withCharRange('0', '9').ofMaxLength(6),
                Arbitraries.strings().withChars('0').ofMaxLength(10))
                .as((digitos, zeros) -> digitos + zeros)
                .map(f -> f.isEmpty() ? null : f);
    }

    @Property
    void deve_decidir_o_valor_como_a_regra_sobre_o_numero(@ForAll boolean negativo,
            @ForAll("inteiros") String inteiros, @ForAll("fracoes") String fracao) {
        // prova: conferir pelo texto não mudou o que entra, o valor nem a escala · mata: não aparar os zeros; 16 no
        // lugar de 15; >= no lugar de > nas casas
        for (String moeda : List.of("JPY", "BRL", "KWD", "CLF")) {
            igualAoNumero(negativo, inteiros, fracao, moeda);
        }
    }

    @Test
    void deve_decidir_o_valor_nas_bordas_de_zero_e_de_quinze_digitos() {
        // prova: zeros à esquerda não contam nos 15, e o zero em qualquer escrita é zero · mata: não aparar os
        // inteiros; 16 no lugar de 15
        String zeros = "0".repeat(20);
        for (String inteiros : List.of("0", "000", zeros, "9".repeat(15), "9".repeat(16), zeros + "9".repeat(15),
                zeros + "9".repeat(16), "1" + "0".repeat(14), "1" + "0".repeat(15))) {
            for (String fracao : new String[] {null, "0", "00", "0000000", "5", "05", "005", "00005", "99"}) {
                for (String moeda : List.of("JPY", "BRL", "KWD", "CLF")) {
                    igualAoNumero(false, inteiros, fracao, moeda);
                    igualAoNumero(true, inteiros, fracao, moeda);
                }
            }
        }
    }

    private static void catchInvalido(StatementParser leitor, byte[] arquivo) {
        Throwable falha = catchThrowable(() -> leitor.parse(arquivo, contexto(PADRAO)));
        if (falha != null) {
            assertThat(falha).isInstanceOf(InvalidPayloadException.class);
        }
    }

    @Test
    void nao_deve_levar_dado_do_extrato_a_log_excecao_nem_texto() {
        // prova: descrição, conta, valor e conteúdo de linha recusada não saem · mata: a linha no LineError ou na
        // mensagem; causa com o trecho; log de depuração do conteúdo
        String canario = "test-canario";
        byte[] bom = ofx(trn("20261201", "-98765.43", "test-canario-fit", "test-canario-memo")
                + trn("test-canario-data", "-1.00", "x", "test-canario-memo"));
        byte[] ruim = utf8(SGML + conta(trn("test-canario-fit")).replace("</OFX>", ""));
        byte[] planilha = csv("01/12/2026;-98765,43;test-canario-csv\ntest-canario-data;-1,00;x\n");
        byte[] aberta = csv("01/12/2026;-1,00;\"test-canario-aberta\n");
        Logger raiz = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        Level nivel = raiz.getLevel();
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        raiz.addAppender(log);
        raiz.setLevel(Level.TRACE);
        try {
            for (Statement lido : List.of(new OfxParser().parse(bom, contexto()),
                    new CsvParser().parse(planilha, contexto(PADRAO)))) {
                assertThat(lido.items()).extracting(ExternalTransaction::amount).hasSize(1);
                assertThat(lido.errors()).hasSize(1);
                assertThat(lido.toString()).doesNotContain(canario, "98765");
            }
            for (Throwable falha : List.of(catchThrowable(() -> new OfxParser().parse(ruim, contexto())),
                    catchThrowable(() -> new CsvParser().parse(aberta, contexto(PADRAO))))) {
                assertThat(falha).isInstanceOf(InvalidPayloadException.class).hasNoCause().hasNoSuppressedExceptions();
                assertThat(falha.toString()).doesNotContain(canario);
            }
        } finally {
            raiz.detachAppender(log);
            raiz.setLevel(nivel);
        }
        assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(m -> m.contains(canario));
    }
}
