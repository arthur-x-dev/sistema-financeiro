package com.fintrack.categories.api;

import com.fintrack.categories.application.port.in.CategoryRule;
import java.util.Arrays;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** O padrão do Jackson converteria {@code 1.5} e {@code "10"} em inteiro, e {@code 0} no primeiro valor do enum. */
final class EntradaDeRegra {

    private EntradaDeRegra() {
    }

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

    /** O nome exato de um valor do enum, em texto. */
    abstract static class Nome<E extends Enum<E>> extends StdDeserializer<E> {

        private final Class<E> tipo;

        Nome(Class<E> tipo) {
            super(tipo);
            this.tipo = tipo;
        }

        @Override
        public E deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return tipo.cast(contexto.handleUnexpectedToken(tipo, p));
            }
            String nome = p.getString();
            return Arrays.stream(tipo.getEnumConstants()).filter(v -> v.name().equals(nome)).findFirst()
                    .orElseGet(() -> tipo.cast(contexto.handleWeirdStringValue(tipo, nome, "valor desconhecido")));
        }
    }

    static final class Campo extends Nome<CategoryRule.MatchField> {

        Campo() {
            super(CategoryRule.MatchField.class);
        }
    }

    static final class Tipo extends Nome<CategoryRule.MatchType> {

        Tipo() {
            super(CategoryRule.MatchType.class);
        }
    }
}
