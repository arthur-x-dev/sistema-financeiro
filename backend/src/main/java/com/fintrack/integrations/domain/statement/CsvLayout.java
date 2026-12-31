package com.fintrack.integrations.domain.statement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Como ler um CSV. Nada é adivinhado: quem informa é a pessoa. Colunas contam a partir de 1. */
public record CsvLayout(Separator separator, int skipLines, int dateColumn, DateFormat dateFormat,
        int descriptionColumn, DecimalSeparator decimalSeparator, Amounts amounts) {

    private static final int MAXIMO_DE_LINHAS_PULADAS = 50;
    private static final int MAXIMO_DE_COLUNAS = 50;

    public enum Separator {
        SEMICOLON,
        COMMA,
        TAB
    }

    public enum DateFormat {
        /** {@code dd/MM/yyyy}. */
        DMY,
        /** {@code yyyy-MM-dd}. */
        YMD
    }

    public enum DecimalSeparator {
        COMMA,
        DOT
    }

    public enum Sign {
        NEGATIVE_IS_DEBIT,
        NEGATIVE_IS_CREDIT
    }

    /** Onde estão os valores. */
    public sealed interface Amounts {

        List<Integer> columns();
    }

    /** Uma coluna com sinal. */
    public record Signed(int column, Sign sign) implements Amounts {

        @Override
        public List<Integer> columns() {
            return List.of(column);
        }
    }

    /** Uma coluna para o débito e outra para o crédito. */
    public record DebitCredit(int debitColumn, int creditColumn) implements Amounts {

        @Override
        public List<Integer> columns() {
            return List.of(debitColumn, creditColumn);
        }
    }

    public CsvLayout {
        if (skipLines < 0 || skipLines > MAXIMO_DE_LINHAS_PULADAS) {
            throw new IllegalArgumentException("linhas puladas fora da faixa");
        }
        List<Integer> colunas = new ArrayList<>(amounts.columns());
        colunas.add(dateColumn);
        colunas.add(descriptionColumn);
        if (colunas.stream().anyMatch(c -> c < 1 || c > MAXIMO_DE_COLUNAS)
                || new HashSet<>(colunas).size() != colunas.size()) {
            throw new IllegalArgumentException("coluna fora da faixa ou repetida");
        }
    }
}
