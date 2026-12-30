package com.fintrack.accounts.api;

import com.fintrack.accounts.domain.AccountType;
import java.util.Arrays;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** O padrão do Jackson converteria {@code 1.5} e {@code "10"} em inteiro, e {@code 0} no primeiro valor do enum. */
final class EntradaEstrita {

    private EntradaEstrita() {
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

    static final class Tipo extends StdDeserializer<AccountType> {

        Tipo() {
            super(AccountType.class);
        }

        @Override
        public AccountType deserialize(JsonParser p, DeserializationContext contexto) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) {
                return (AccountType) contexto.handleUnexpectedToken(AccountType.class, p);
            }
            String nome = p.getString();
            return Arrays.stream(AccountType.values()).filter(t -> t.name().equals(nome)).findFirst()
                    .orElseGet(() -> (AccountType) contexto.handleWeirdStringValue(AccountType.class, nome,
                            "tipo de conta desconhecido"));
        }
    }
}
