package com.fintrack.integrations.infrastructure.statement;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.ExternalTransaction.Direction;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidPayloadException.Reason;
import com.fintrack.integrations.domain.statement.CsvLayout;
import com.fintrack.integrations.domain.statement.LineError;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementContext;
import com.fintrack.integrations.domain.statement.StatementParser;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** CSV com as aspas da RFC 4180 e o layout que a pessoa informa, em uma passada. */
public final class CsvParser implements StatementParser {

    private static final Pattern DMY = Pattern.compile("([0-9]{2})/([0-9]{2})/([0-9]{4})");
    private static final Pattern YMD = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    private final OfxParser ofx = new OfxParser();

    @Override
    public boolean recognizes(byte[] content) {
        return !ofx.recognizes(content);
    }

    @Override
    public Statement parse(byte[] content, StatementContext context) {
        String texto = Leitura.decodificar(content);
        CsvLayout layout = context.csv();
        if (layout == null) {
            throw new InvalidPayloadException(Reason.MISSING_LAYOUT);
        }
        char separador = separador(layout.separator());

        int inicio = 0;
        int linha = 1;
        String cabecalho = null;
        while (linha <= layout.skipLines() && inicio < texto.length()) {
            int fim = texto.indexOf('\n', inicio);
            fim = fim < 0 ? texto.length() : fim;
            cabecalho = texto.substring(inicio, fim);
            inicio = fim + 1;
            linha++;
        }
        // sem linha pulada não há cabeçalho que diga quantas colunas existem
        int colunas = cabecalho == null
                ? Integer.MAX_VALUE
                : new Registros(cabecalho, 0, 1, separador).proximo().campos().size();

        List<ExternalTransaction> itens = new ArrayList<>();
        List<LineError> erros = new ArrayList<>();
        Map<String, Integer> iguais = new HashMap<>();
        Registros registros = new Registros(texto, inicio, linha, separador);
        int contados = 0;
        while (registros.haMais()) {
            Registro registro = registros.proximo();
            if (registro.semAspaFinal()) {
                throw new InvalidPayloadException(Reason.UNCLOSED_QUOTE);
            }
            if (!registro.longo() && registro.campos().stream().allMatch(String::isBlank)) {
                continue;
            }
            if (++contados > Leitura.MAXIMO_DE_LINHAS) {
                throw new InvalidPayloadException(Reason.TOO_MANY_LINES);
            }
            try {
                itens.add(converter(registro, colunas, context, iguais));
            } catch (LinhaRecusada recusada) {
                erros.add(new LineError(registro.linha(), recusada.code()));
            }
        }
        return new Statement(context.currency(), itens, erros);
    }

    private static char separador(CsvLayout.Separator separador) {
        return switch (separador) {
            case SEMICOLON -> ';';
            case COMMA -> ',';
            case TAB -> '\t';
        };
    }

    private static ExternalTransaction converter(Registro registro, int colunas, StatementContext contexto,
            Map<String, Integer> iguais) {
        CsvLayout layout = contexto.csv();
        List<String> campos = registro.campos();
        if (registro.longo()) {
            throw new LinhaRecusada(LineError.Code.LINE_TOO_LONG);
        }
        if (registro.malformado()) {
            throw new LinhaRecusada(LineError.Code.MALFORMED_QUOTE);
        }
        int maior = Math.max(layout.dateColumn(), layout.descriptionColumn());
        for (int coluna : layout.amounts().columns()) {
            maior = Math.max(maior, coluna);
        }
        if (campos.size() < maior) {
            throw new LinhaRecusada(LineError.Code.MISSING_COLUMN);
        }
        for (int i = colunas; i < campos.size(); i++) {
            if (!campos.get(i).isEmpty()) {
                throw new LinhaRecusada(LineError.Code.EXTRA_COLUMN);
            }
        }
        LocalDate dia = dia(campo(campos, layout.dateColumn()), layout.dateFormat());
        Lancamento lancamento = lancamento(campos, layout, contexto.currency());
        String descricao = Leitura.limpar(campos.get(layout.descriptionColumn() - 1));
        if (descricao == null) {
            throw new LinhaRecusada(LineError.Code.MISSING_DESCRIPTION);
        }
        String chave = String.join("\0", contexto.accountId().toString(), dia.toString(),
                lancamento.valor().toPlainString(), lancamento.sentido().name(), normalizar(descricao));
        int posicao = iguais.merge(chave, 1, Integer::sum);
        return new ExternalTransaction(Leitura.id("csv", chave, Integer.toString(posicao)),
                contexto.accountId().toString(), new Money(lancamento.valor(), contexto.currency()),
                lancamento.sentido(), ExternalTransaction.Status.POSTED, Leitura.meioDia(dia, contexto.zone()),
                descricao, null);
    }

    /** O campo da coluna, aparado; o espaço que não quebra conta como espaço. */
    private static String campo(List<String> campos, int coluna) {
        return campos.get(coluna - 1).replace('\u00a0', ' ').strip();
    }

    private static LocalDate dia(String texto, CsvLayout.DateFormat formato) {
        boolean diaPrimeiro = formato == CsvLayout.DateFormat.DMY;
        Matcher partes = (diaPrimeiro ? DMY : YMD).matcher(texto);
        if (!partes.matches()) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
        return Leitura.dia(partes.group(diaPrimeiro ? 3 : 1), partes.group(2), partes.group(diaPrimeiro ? 1 : 3));
    }

    /** Valor sem sinal e o sentido dele. */
    private record Lancamento(BigDecimal valor, Direction sentido) {
    }

    private static Lancamento lancamento(List<String> campos, CsvLayout layout, CurrencyCode moeda) {
        return switch (layout.amounts()) {
            case CsvLayout.Signed comSinal -> {
                BigDecimal valor = valor(campo(campos, comSinal.column()), layout.decimalSeparator(), moeda);
                if (valor.signum() == 0) {
                    throw new LinhaRecusada(LineError.Code.ZERO_AMOUNT);
                }
                boolean negativoEDebito = comSinal.sign() == CsvLayout.Sign.NEGATIVE_IS_DEBIT;
                yield new Lancamento(valor.abs(),
                        valor.signum() < 0 == negativoEDebito ? Direction.DEBIT : Direction.CREDIT);
            }
            case CsvLayout.DebitCredit duas -> {
                BigDecimal debito = opcional(campo(campos, duas.debitColumn()), layout.decimalSeparator(), moeda);
                BigDecimal credito = opcional(campo(campos, duas.creditColumn()), layout.decimalSeparator(), moeda);
                // exatamente um dos dois, e o menos não vale no crédito
                if (debito.signum() == 0 == (credito.signum() == 0) || credito.signum() < 0) {
                    throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
                }
                yield debito.signum() == 0
                        ? new Lancamento(credito, Direction.CREDIT)
                        : new Lancamento(debito.abs(), Direction.DEBIT);
            }
        };
    }

    private static BigDecimal opcional(String texto, CsvLayout.DecimalSeparator decimal, CurrencyCode moeda) {
        return texto.isEmpty() ? BigDecimal.ZERO : valor(texto, decimal, moeda);
    }

    /** Sinal antes ou depois do {@code R$} opcional, e um só. */
    private static BigDecimal valor(String texto, CsvLayout.DecimalSeparator decimal, CurrencyCode moeda) {
        String resto = texto;
        String antes = sinal(resto);
        resto = resto.substring(antes.length()).stripLeading();
        if (resto.startsWith("R$")) {
            resto = resto.substring(2).stripLeading();
        }
        String depois = sinal(resto);
        resto = resto.substring(depois.length());

        boolean virgula = decimal == CsvLayout.DecimalSeparator.COMMA;
        int casa = resto.indexOf(virgula ? ',' : '.');
        String inteiros = casa < 0 ? resto : resto.substring(0, casa);
        String fracao = casa < 0 ? null : resto.substring(casa + 1);
        if (!antes.isEmpty() && !depois.isEmpty() || fracao != null && !Leitura.soDigitos(fracao)) {
            throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
        }
        boolean negativo = "-".equals(antes) || "-".equals(depois);
        return Leitura.valor(negativo, semMilhar(inteiros, virgula ? "\\." : ","), fracao, moeda);
    }

    private static String sinal(String texto) {
        return texto.startsWith("-") || texto.startsWith("+") ? texto.substring(0, 1) : "";
    }

    /** Milhar só em grupos de três: «1.23» não é 123. */
    private static String semMilhar(String inteiros, String milhar) {
        String[] grupos = inteiros.split(milhar, -1);
        if (grupos.length > 1 && grupos[0].length() > 3) {
            throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
        }
        for (int i = 0; i < grupos.length; i++) {
            if (!Leitura.soDigitos(grupos[i]) || i > 0 && grupos[i].length() != 3) {
                throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
            }
        }
        return String.join("", grupos);
    }

    /**
     * A descrição como entra no id. Congelada: o id é persistido, e mudar qualquer passo duplica o que já foi
     * importado.
     */
    private static String normalizar(String descricao) {
        String decomposta = Normalizer.normalize(descricao, Normalizer.Form.NFD);
        StringBuilder semMarcas = new StringBuilder(decomposta.length());
        decomposta.codePoints().filter(c -> Character.getType(c) != Character.NON_SPACING_MARK)
                .forEach(semMarcas::appendCodePoint);
        // tirar uma marca solta pode deixar dois espaços juntos
        return semMarcas.toString().toLowerCase(Locale.ROOT).replaceAll(" {2,}", " ").strip();
    }

    /**
     * Um registro. Passado o teto, os campos param de crescer e só {@code longo} importa.
     *
     * @param linha a linha física em que o registro começa
     */
    private record Registro(int linha, List<String> campos, boolean longo, boolean malformado,
            boolean semAspaFinal) {
    }

    /** Parte o texto em registros, caractere a caractere. */
    private static final class Registros {

        private final String texto;
        private final char separador;
        private int em;
        private int linha;

        private Registros(String texto, int em, int linha, char separador) {
            this.texto = texto;
            this.em = em;
            this.linha = linha;
            this.separador = separador;
        }

        private boolean haMais() {
            return em < texto.length();
        }

        private Registro proximo() {
            int inicio = em;
            int primeiraLinha = linha;
            List<String> campos = new ArrayList<>();
            StringBuilder campo = new StringBuilder();
            boolean comecoDeCampo = true;
            boolean entreAspas = false;
            boolean malformado = false;
            while (em < texto.length()) {
                char c = texto.charAt(em);
                if (c == '\n') {
                    linha++;
                    if (!entreAspas) {
                        break;
                    }
                }
                boolean cabe = em - inicio < Leitura.MAXIMO_POR_LINHA;
                em++;
                if (entreAspas) {
                    if (c == '"' && em < texto.length() && texto.charAt(em) == '"') {
                        // aspas dobradas são uma aspa
                        em++;
                    } else if (c == '"') {
                        entreAspas = false;
                        malformado |= em < texto.length() && texto.charAt(em) != separador
                                && texto.charAt(em) != '\n';
                        continue;
                    }
                } else if (c == separador) {
                    if (cabe) {
                        campos.add(campo.toString());
                        campo.setLength(0);
                    }
                    comecoDeCampo = true;
                    continue;
                } else if (c == '"' && comecoDeCampo) {
                    entreAspas = true;
                    comecoDeCampo = false;
                    continue;
                }
                comecoDeCampo = false;
                if (cabe) {
                    campo.append(c);
                }
            }
            boolean longo = em - inicio > Leitura.MAXIMO_POR_LINHA;
            // o fim de linha que encerra o registro não conta no tamanho
            if (em < texto.length()) {
                em++;
            }
            campos.add(campo.toString());
            return new Registro(primeiraLinha, campos, longo, malformado, entreAspas);
        }
    }
}
