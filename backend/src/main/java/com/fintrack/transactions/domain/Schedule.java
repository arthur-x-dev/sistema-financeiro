package com.fintrack.transactions.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A regra das datas de uma recorrência. O dia, e na anual o mês, vêm da primeira data e não da ocorrência anterior: o
 * dia 31 e o 29 de fevereiro caem no último dia do mês mais curto e voltam depois. {@code month} e {@code day} são zero
 * onde a frequência não os usa.
 */
public record Schedule(Frequency frequency, int month, int day) {

    private static final Pattern RRULE = Pattern.compile(
            "FREQ=(WEEKLY|MONTHLY|YEARLY)(?:;BYMONTH=([0-9]{1,2}))?(?:;BYMONTHDAY=([0-9]{1,2}))?");

    /** A regra de uma sequência que começa em {@code first}. */
    public static Schedule of(Frequency frequency, LocalDate first) {
        return switch (frequency) {
            case WEEKLY -> new Schedule(frequency, 0, 0);
            case MONTHLY -> new Schedule(frequency, 0, first.getDayOfMonth());
            case YEARLY -> new Schedule(frequency, first.getMonthValue(), first.getDayOfMonth());
        };
    }

    /** A regra gravada por {@link #rrule()}. */
    public static Schedule parse(String rrule) {
        Matcher partes = RRULE.matcher(rrule);
        if (!partes.matches()) {
            throw new IllegalArgumentException("regra desconhecida");
        }
        return new Schedule(Frequency.valueOf(partes.group(1)), numero(partes.group(2)), numero(partes.group(3)));
    }

    /** A regra no formato da coluna {@code rrule} (RFC 5545). */
    public String rrule() {
        return switch (frequency) {
            case WEEKLY -> "FREQ=WEEKLY";
            case MONTHLY -> "FREQ=MONTHLY;BYMONTHDAY=" + day;
            case YEARLY -> "FREQ=YEARLY;BYMONTH=" + month + ";BYMONTHDAY=" + day;
        };
    }

    /** A data seguinte a {@code date}, que é uma data desta sequência. */
    public LocalDate after(LocalDate date) {
        return switch (frequency) {
            case WEEKLY -> date.plusWeeks(1);
            case MONTHLY -> noDia(YearMonth.from(date).plusMonths(1));
            case YEARLY -> noDia(YearMonth.of(date.getYear() + 1, month));
        };
    }

    private LocalDate noDia(YearMonth mes) {
        return mes.atDay(Math.min(day, mes.lengthOfMonth()));
    }

    private static int numero(String texto) {
        return texto == null ? 0 : Integer.parseInt(texto);
    }
}
