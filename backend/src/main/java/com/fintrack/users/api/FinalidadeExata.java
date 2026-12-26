package com.fintrack.users.api;

import com.fintrack.users.application.port.in.ConsentPurpose;
import java.util.Arrays;
import java.util.Optional;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * A finalidade pelo nome exato. O padrão do Jackson e do Spring apara espaços, e o do Jackson aceita ainda a posição no enum:
 * {@code 0} viraria {@code TERMS}.
 */
final class FinalidadeExata extends StdDeserializer<ConsentPurpose> {

    FinalidadeExata() {
        super(ConsentPurpose.class);
    }

    static Optional<ConsentPurpose> de(String nome) {
        return Arrays.stream(ConsentPurpose.values()).filter(f -> f.name().equals(nome)).findFirst();
    }

    @Override
    public ConsentPurpose deserialize(JsonParser p, DeserializationContext contexto) {
        if (!p.hasToken(JsonToken.VALUE_STRING)) {
            return (ConsentPurpose) contexto.handleUnexpectedToken(ConsentPurpose.class, p);
        }
        String nome = p.getString();
        return de(nome).orElseGet(() -> (ConsentPurpose) contexto.handleWeirdStringValue(ConsentPurpose.class, nome,
                "finalidade desconhecida"));
    }
}
