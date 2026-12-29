package com.fintrack.users.api;

import com.fintrack.shared.web.TextoDeEntrada;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** Só texto JSON: o padrão do Jackson converteria número e booleano. */
final class TextoEstrito extends StdDeserializer<String> {

    TextoEstrito() {
        super(String.class);
    }

    @Override
    public String deserialize(JsonParser p, DeserializationContext contexto) {
        if (!p.hasToken(JsonToken.VALUE_STRING)) {
            return (String) contexto.handleUnexpectedToken(String.class, p);
        }
        return TextoDeEntrada.exigir(p.getString(), contexto);
    }
}
