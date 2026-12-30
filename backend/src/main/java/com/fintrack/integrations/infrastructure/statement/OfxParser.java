package com.fintrack.integrations.infrastructure.statement;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidPayloadException.Reason;
import com.fintrack.integrations.domain.statement.LineError;
import com.fintrack.integrations.domain.statement.Statement;
import com.fintrack.integrations.domain.statement.StatementContext;
import com.fintrack.integrations.domain.statement.StatementParser;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OFX 1.x (SGML) e 2.x (XML) com o mesmo leitor de marcas, em uma passada. Nenhum analisador XML: não há DTD nem
 * entidade externa a resolver.
 */
public final class OfxParser implements StatementParser {

    /** Onde o começo do arquivo é procurado. */
    private static final int COMECO = 4_096;
    /** O teto do OFX para o maior dos campos que formam o id. */
    private static final int MAXIMO_DO_IDENTIFICADOR = 255;

    /** {@code AAAAMMDD}, com ou sem {@code HHMMSS} e milissegundos. */
    private static final Pattern DATA_E_HORA = Pattern.compile("[0-9]{8}|[0-9]{14}|[0-9]{14}\\.[0-9]{3}");
    private static final Pattern FUSO = Pattern.compile("[+-]?[0-9]{1,2}|[+-]?[0-9]{1,2}\\.[0-9]{1,2}");

    @Override
    public boolean recognizes(byte[] content) {
        int inicio = Leitura.inicioSemBom(content);
        // só as marcas, em ASCII, interessam aqui
        String comeco = new String(content, inicio, Math.min(content.length - inicio, COMECO),
                StandardCharsets.ISO_8859_1);
        int em = 0;
        while (em >= 0) {
            while (em < comeco.length() && Character.isWhitespace(comeco.charAt(em))) {
                em++;
            }
            if (comeco.startsWith("<?", em)) {
                em = depoisDe(comeco, "?>", em);
            } else if (comeco.startsWith("<!--", em)) {
                em = depoisDe(comeco, "-->", em);
            } else {
                return comeco.startsWith("OFXHEADER", em) || comeco.startsWith("<OFX>", em);
            }
        }
        return false;
    }

    private static int depoisDe(String texto, String fim, int de) {
        int em = texto.indexOf(fim, de);
        return em < 0 ? -1 : em + fim.length();
    }

    @Override
    public Statement parse(byte[] content, StatementContext context) {
        String texto = Leitura.decodificar(content);
        if (texto.contains("<!DOCTYPE") || texto.contains("<!ENTITY")) {
            throw new InvalidPayloadException(Reason.FORBIDDEN_MARKUP);
        }
        if (!recognizes(content)) {
            throw new InvalidPayloadException(Reason.UNRECOGNIZED_FORMAT);
        }
        Marcas marcas = new Marcas(texto);
        marcas.ler();
        Conta conta = contaUnica(marcas.extratos);

        List<ExternalTransaction> itens = new ArrayList<>();
        List<LineError> erros = new ArrayList<>();
        Map<String, Set<String>> vistos = new HashMap<>();
        for (Transacao transacao : marcas.transacoes) {
            try {
                itens.add(converter(transacao, conta, context, vistos));
            } catch (LinhaRecusada recusada) {
                erros.add(new LineError(transacao.linha, recusada.code()));
            }
        }
        return new Statement(conta.moeda(), itens, erros);
    }

    private record Conta(String banco, String numero, CurrencyCode moeda) {
    }

    private static Conta contaUnica(List<Map<String, String>> extratos) {
        Conta unica = null;
        for (Map<String, String> extrato : extratos) {
            String numero = extrato.get("ACCTID");
            // sem banco vale, como no cartão; banco que veio e não serve, não
            String banco = extrato.getOrDefault("BANKID", "");
            if (numero == null || !serveAoId(numero) || !serveAoId(banco)) {
                throw new InvalidPayloadException(Reason.MISSING_ACCOUNT);
            }
            Conta conta = new Conta(banco, numero, moeda(extrato.get("CURDEF")));
            if (unica != null && !unica.equals(conta)) {
                throw new InvalidPayloadException(Reason.MULTIPLE_ACCOUNTS);
            }
            unica = conta;
        }
        if (unica == null) {
            throw new InvalidPayloadException(Reason.UNRECOGNIZED_FORMAT);
        }
        return unica;
    }

    /**
     * O que pode entrar no id: curto, porque a conta é relida em cada transação; sem controle, porque o {@code \0}
     * separa as partes; sem surrogate solto, que viraria «?» nos bytes do hash.
     */
    private static boolean serveAoId(String campo) {
        return campo.length() <= MAXIMO_DO_IDENTIFICADOR && campo.codePoints()
                .noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }

    private static CurrencyCode moeda(String codigo) {
        if (codigo != null) {
            try {
                return new CurrencyCode(codigo);
            } catch (IllegalArgumentException desconhecida) {
                throw new InvalidPayloadException(Reason.INVALID_CURRENCY);
            }
        }
        throw new InvalidPayloadException(Reason.INVALID_CURRENCY);
    }

    private static ExternalTransaction converter(Transacao transacao, Conta conta, StatementContext contexto,
            Map<String, Set<String>> vistos) {
        if (transacao.tamanho > Leitura.MAXIMO_POR_LINHA) {
            throw new LinhaRecusada(LineError.Code.LINE_TOO_LONG);
        }
        if (transacao.outraMoeda) {
            throw new LinhaRecusada(LineError.Code.FOREIGN_CURRENCY);
        }
        String fitid = transacao.campos.get("FITID");
        if (fitid == null || !serveAoId(fitid)) {
            throw new LinhaRecusada(LineError.Code.MISSING_ID);
        }
        Instant quando = instante(transacao.campos.getOrDefault("DTPOSTED", ""), contexto.zone());
        BigDecimal valor = valor(transacao.campos.getOrDefault("TRNAMT", ""), conta.moeda());
        String memo = Leitura.limpar(transacao.campos.get("MEMO"));
        String nome = Leitura.limpar(transacao.campos.get("NAME"));
        String descricao = memo != null ? memo : nome;
        if (descricao == null) {
            throw new LinhaRecusada(LineError.Code.MISSING_DESCRIPTION);
        }
        // a ordem da repetição conta só o que foi aceito
        Set<String> doFitid = vistos.computeIfAbsent(fitid, chave -> new HashSet<>());
        if (!doFitid.add(conteudo(quando, valor, descricao, nome))) {
            throw new LinhaRecusada(LineError.Code.REPEATED_ID);
        }
        String id = doFitid.size() == 1
                ? Leitura.id("ofx", conta.banco(), conta.numero(), fitid)
                : Leitura.id("ofx", conta.banco(), conta.numero(), fitid, Integer.toString(doFitid.size()));
        return new ExternalTransaction(id, contexto.accountId().toString(), new Money(valor.abs(), conta.moeda()),
                valor.signum() < 0 ? ExternalTransaction.Direction.DEBIT : ExternalTransaction.Direction.CREDIT,
                ExternalTransaction.Status.POSTED, quando, descricao, nome);
    }

    /** Sinal, dígitos e, depois de vírgula ou ponto, a fração. Sem milhar. */
    /**
     * O que distingue dois lançamentos com o mesmo {@code FITID}. É texto, e não record, porque o arquivo escolhe textos
     * de mesmo {@code hashCode}, e o {@code HashMap} só não degrada para busca linear com chave {@code Comparable}. O
     * texto limpo não tem {@code \0} nem é vazio: o vazio é a falta do nome.
     */
    private static String conteudo(Instant quando, BigDecimal valor, String descricao, String nome) {
        return String.join("\0", quando.toString(), valor.toPlainString(), descricao, Objects.toString(nome, ""));
    }

    private static BigDecimal valor(String texto, CurrencyCode moeda) {
        boolean negativo = texto.startsWith("-");
        String numero = negativo || texto.startsWith("+") ? texto.substring(1) : texto;
        int decimal = Math.max(numero.indexOf('.'), numero.indexOf(','));
        String inteiros = decimal < 0 ? numero : numero.substring(0, decimal);
        String fracao = decimal < 0 ? null : numero.substring(decimal + 1);
        if (!Leitura.soDigitos(inteiros) || fracao != null && !Leitura.soDigitos(fracao)) {
            throw new LinhaRecusada(LineError.Code.INVALID_AMOUNT);
        }
        BigDecimal valor = Leitura.valor(negativo, inteiros, fracao, moeda);
        if (valor.signum() == 0) {
            throw new LinhaRecusada(LineError.Code.ZERO_AMOUNT);
        }
        return valor;
    }

    /** O número do fuso vale, e o nome não; hora sem fuso é a da pessoa. */
    private static Instant instante(String texto, ZoneId fusoDaPessoa) {
        int abre = texto.indexOf('[');
        String quando = abre < 0 ? texto : texto.substring(0, abre);
        if (!DATA_E_HORA.matcher(quando).matches()) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
        ZoneId fuso = abre < 0 ? fusoDaPessoa : fuso(texto.substring(abre));
        LocalDate dia = Leitura.dia(quando.substring(0, 4), quando.substring(4, 6), quando.substring(6, 8));
        if (quando.length() == 8) {
            return Leitura.meioDia(dia, fusoDaPessoa);
        }
        int nanos = quando.length() == 14 ? 0 : Integer.parseInt(quando.substring(15)) * 1_000_000;
        try {
            LocalTime hora = LocalTime.of(Integer.parseInt(quando.substring(8, 10)),
                    Integer.parseInt(quando.substring(10, 12)), Integer.parseInt(quando.substring(12, 14)), nanos);
            return LocalDateTime.of(dia, hora).atZone(fuso).toInstant();
        } catch (DateTimeException foraDaFaixa) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
    }

    /** {@code [fuso]} ou {@code [fuso:nome]}, que fecha o campo. */
    private static ZoneOffset fuso(String colchetes) {
        int fecha = colchetes.indexOf(']');
        if (fecha != colchetes.length() - 1 || colchetes.lastIndexOf('[') != 0) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
        int nome = colchetes.indexOf(':');
        String horas = colchetes.substring(1, nome < 0 ? fecha : nome);
        if (!FUSO.matcher(horas).matches()) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
        try {
            return deslocamento(horas);
        } catch (DateTimeException foraDaFaixa) {
            throw new LinhaRecusada(LineError.Code.INVALID_DATE);
        }
    }

    /** Horas com fração decimal: {@code +5.75} são 5 h 45 min. */
    private static ZoneOffset deslocamento(String horas) {
        return ZoneOffset.ofTotalSeconds(new BigDecimal(horas).multiply(BigDecimal.valueOf(3_600)).intValue());
    }

    /** Um {@code STMTTRN} como veio. */
    private static final class Transacao {

        private final int linha;
        private final int inicio;
        private final Map<String, String> campos = new HashMap<>();
        private boolean outraMoeda;
        private int tamanho;

        private Transacao(int linha, int inicio) {
            this.linha = linha;
            this.inicio = inicio;
        }
    }

    /**
     * A passada sobre as marcas. Sem pilha nem recursão: só os agregados conhecidos são acompanhados, e o resto passa
     * por qualquer profundidade. Um campo vale o texto entre a marca que o abre e a próxima marca.
     */
    private static final class Marcas {

        private static final Pattern ENTIDADE = Pattern
                .compile("&(?:(amp|lt|gt|quot|apos)|#([0-9]{1,7})|#x([0-9a-fA-F]{1,6}));");

        private final String texto;
        private final List<Map<String, String>> extratos = new ArrayList<>();
        private final List<Transacao> transacoes = new ArrayList<>();
        private final StringBuilder valor = new StringBuilder();

        private String aberta;
        private Map<String, String> extrato;
        private boolean contaDeOrigem;
        private Transacao transacao;
        private boolean fechado;
        private int linha = 1;
        private int contadoAte;

        private Marcas(String texto) {
            this.texto = texto;
        }

        private void ler() {
            int em = 0;
            while (em < texto.length() && !fechado) {
                int marca = texto.indexOf('<', em);
                if (marca < 0) {
                    break;
                }
                if (marca > em) {
                    valor.append(decodificarEntidades(texto.substring(em, marca)));
                }
                em = marca(marca);
            }
            if (!fechado) {
                throw new InvalidPayloadException(Reason.TRUNCATED);
            }
        }

        /** Trata o {@code <} em {@code de} e devolve onde a leitura continua. */
        private int marca(int de) {
            if (texto.startsWith("<!--", de)) {
                return ateOFim("-->", de + 4);
            }
            if (texto.startsWith("<![CDATA[", de)) {
                int inicio = de + 9;
                int fim = texto.indexOf("]]>", inicio);
                valor.append(texto, inicio, fim < 0 ? texto.length() : fim);
                return fim < 0 ? texto.length() : fim + 3;
            }
            if (texto.startsWith("<?", de)) {
                return ateOFim("?>", de + 2);
            }
            boolean fecha = texto.startsWith("</", de);
            int inicio = de + (fecha ? 2 : 1);
            int fim = inicio;
            while (fim < texto.length() && doNome(texto.charAt(fim))) {
                fim++;
            }
            if (fim == inicio || fim == texto.length() || texto.charAt(fim) != '>') {
                // não é marca: o sinal é texto
                valor.append('<');
                return de + 1;
            }
            String nome = texto.substring(inicio, fim);
            guardarCampo();
            if (fecha) {
                fechar(nome, fim + 1);
            } else {
                abrir(nome, de);
            }
            return fim + 1;
        }

        private int ateOFim(String fim, int de) {
            int em = texto.indexOf(fim, de);
            return em < 0 ? texto.length() : em + fim.length();
        }

        private static boolean doNome(char c) {
            return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '.' || c == '_';
        }

        private void abrir(String nome, int de) {
            aberta = nome;
            switch (nome) {
                case "STMTRS", "CCSTMTRS" -> {
                    extrato = new HashMap<>();
                    extratos.add(extrato);
                }
                case "BANKACCTFROM", "CCACCTFROM" -> contaDeOrigem = true;
                case "STMTTRN" -> abrirTransacao(de);
                case "CURRENCY" -> {
                    if (transacao != null) {
                        transacao.outraMoeda = true;
                    }
                }
                default -> {
                    // marca sem efeito
                }
            }
        }

        private void fechar(String nome, int ate) {
            switch (nome) {
                case "BANKACCTFROM", "CCACCTFROM" -> contaDeOrigem = false;
                case "STMTTRN", "BANKTRANLIST" -> fecharTransacao(ate);
                case "OFX" -> {
                    fecharTransacao(ate);
                    fechado = true;
                }
                default -> {
                    // marca sem efeito
                }
            }
        }

        private void abrirTransacao(int de) {
            fecharTransacao(de);
            contaDeOrigem = false;
            if (transacoes.size() == Leitura.MAXIMO_DE_LINHAS) {
                throw new InvalidPayloadException(Reason.TOO_MANY_LINES);
            }
            for (; contadoAte < de; contadoAte++) {
                if (texto.charAt(contadoAte) == '\n') {
                    linha++;
                }
            }
            transacao = new Transacao(linha, de);
            transacoes.add(transacao);
        }

        private void fecharTransacao(int ate) {
            if (transacao != null) {
                transacao.tamanho = ate - transacao.inicio;
                transacao = null;
            }
        }

        private void guardarCampo() {
            String conteudo = aparar(valor);
            valor.setLength(0);
            String campo = aberta;
            aberta = null;
            if (campo == null || conteudo.isEmpty()) {
                return;
            }
            switch (campo) {
                case "CURDEF" -> guardar(extrato, campo, conteudo);
                case "BANKID", "ACCTID" -> guardar(contaDeOrigem ? extrato : null, campo, conteudo);
                case "DTPOSTED", "TRNAMT", "FITID", "MEMO", "NAME" ->
                        guardar(transacao == null ? null : transacao.campos, campo, conteudo);
                default -> {
                    // campo que não é lido
                }
            }
        }

        /**
         * Tira só o espaçamento do arquivo (espaço, tabulação e fim de linha). Qualquer outro controle fica: um campo
         * que só tem ele não pode passar por ausente.
         */
        private static String aparar(CharSequence texto) {
            int inicio = 0;
            int fim = texto.length();
            while (inicio < fim && espacamento(texto.charAt(inicio))) {
                inicio++;
            }
            while (fim > inicio && espacamento(texto.charAt(fim - 1))) {
                fim--;
            }
            return texto.subSequence(inicio, fim).toString();
        }

        private static boolean espacamento(char c) {
            return c == ' ' || c == '\t' || c == '\n';
        }

        private static void guardar(Map<String, String> onde, String campo, String conteudo) {
            if (onde != null) {
                onde.putIfAbsent(campo, conteudo);
            }
        }

        /**
         * As cinco do XML e as numéricas, uma vez só; o resto é texto. Controle escrito como entidade vira
         * {@code \0}, que {@link #aparar} não tira.
         */
        private static String decodificarEntidades(String trecho) {
            return ENTIDADE.matcher(trecho).replaceAll(achada -> Matcher.quoteReplacement(entidade(achada)));
        }

        private static String entidade(MatchResult achada) {
            if (achada.group(1) != null) {
                return switch (achada.group(1)) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    default -> "'";
                };
            }
            int codigo = achada.group(2) != null
                    ? Integer.parseInt(achada.group(2))
                    : Integer.parseInt(achada.group(3), 16);
            if (!Character.isValidCodePoint(codigo)) {
                return achada.group();
            }
            return Character.isISOControl(codigo) ? "\0" : Character.toString(codigo);
        }
    }
}
