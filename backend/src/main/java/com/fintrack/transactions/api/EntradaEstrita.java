package com.fintrack.transactions.api;

import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * O padrão do Jackson converteria número em instante e em posição do enum, texto ou número em booleano, e texto ou
 * decimal em inteiro.
 */
final class EntradaEstrita {

    private EntradaEstrita() {
    }

    static final class Sentido extends StdDeserializer<Direction> {

        Sentido() {
            super(Direction.class);
        }

        @Override
        public Direction deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return (Direction) contexto.handleUnexpectedToken(Direction.class, p);
            }
            String nome = p.getString();
            return Arrays.stream(Direction.values()).filter(d -> d.name().equals(nome)).findFirst()
                    .orElseGet(() -> (Direction) contexto.handleWeirdStringValue(Direction.class, nome,
                            "sentido desconhecido"));
        }
    }

    static final class Periodicidade extends StdDeserializer<Frequency> {

        Periodicidade() {
            super(Frequency.class);
        }

        @Override
        public Frequency deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return (Frequency) contexto.handleUnexpectedToken(Frequency.class, p);
            }
            String nome = p.getString();
            return Arrays.stream(Frequency.values()).filter(f -> f.name().equals(nome)).findFirst()
                    .orElseGet(() -> (Frequency) contexto.handleWeirdStringValue(Frequency.class, nome,
                            "frequencia desconhecida"));
        }
    }

    /** Só texto {@code aaaa-mm-dd}: o {@code LocalDate} sozinho aceitaria lista, número e ano com sinal. */
    static final class Dia extends StdDeserializer<LocalDate> {

        private static final Pattern FORMA = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

        Dia() {
            super(LocalDate.class);
        }

        @Override
        public LocalDate deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return (LocalDate) contexto.handleUnexpectedToken(LocalDate.class, p);
            }
            String texto = p.getString();
            if (FORMA.matcher(texto).matches()) {
                try {
                    return LocalDate.parse(texto);
                } catch (DateTimeException e) {
                    // dia que não existe: recusado abaixo, como a forma errada
                }
            }
            return (LocalDate) contexto.handleWeirdStringValue(LocalDate.class, texto, "dia sem a forma esperada");
        }
    }

    /** Só texto ISO 8601 com o fuso escrito. */
    static final class Instante extends StdDeserializer<Instant> {

        Instante() {
            super(Instant.class);
        }

        @Override
        public Instant deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return (Instant) contexto.handleUnexpectedToken(Instant.class, p);
            }
            String texto = p.getString();
            try {
                return OffsetDateTime.parse(texto).toInstant();
            } catch (DateTimeParseException e) {
                return (Instant) contexto.handleWeirdStringValue(Instant.class, texto, "data sem a forma esperada");
            }
        }
    }

    /** Só lista de textos, já normalizados; o teto e a regra de cada um são do {@link ListaDeTags}. */
    static final class Tags extends StdDeserializer<List<String>> {

        Tags() {
            super(List.class);
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<String> deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.START_ARRAY)) {
                return (List<String>) contexto.handleUnexpectedToken(List.class, p);
            }
            List<String> tags = new ArrayList<>();
            while (p.nextToken() != JsonToken.END_ARRAY) {
                if (!p.hasToken(JsonToken.VALUE_STRING)) {
                    return (List<String>) contexto.handleUnexpectedToken(List.class, p);
                }
                tags.add(TextoDeTag.normalizar(p.getString()));
            }
            return tags;
        }
    }

    /** Só número inteiro que cabe num {@code int}: sem converter texto ou decimal, e sem dar a volta. */
    static final class Inteiro extends StdDeserializer<Integer> {

        Inteiro() {
            super(Integer.class);
        }

        @Override
        public Integer deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_NUMBER_INT) || p.getNumberType() != JsonParser.NumberType.INT) {
                return (Integer) contexto.handleUnexpectedToken(Integer.class, p);
            }
            return p.getIntValue();
        }
    }

    static final class Booleano extends StdDeserializer<Boolean> {

        Booleano() {
            super(Boolean.class);
        }

        @Override
        public Boolean deserialize(JsonParser p, DeserializationContext contexto) {
            if (p.hasToken(JsonToken.VALUE_TRUE)) {
                return Boolean.TRUE;
            }
            if (p.hasToken(JsonToken.VALUE_FALSE)) {
                return Boolean.FALSE;
            }
            return (Boolean) contexto.handleUnexpectedToken(Boolean.class, p);
        }
    }
}
