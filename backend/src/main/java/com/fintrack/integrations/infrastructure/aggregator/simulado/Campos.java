package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.port.InvalidPayloadException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Leitura conferida do JSON do provedor (docs/integrations.md, seção 1). Lê a árvore, então campo desconhecido é
 * ignorado; campo obrigatório ausente, nulo, de outro tipo ou fora da forma é {@link InvalidPayloadException}.
 */
final class Campos {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern INSTANTE = Pattern.compile(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})");

    private Campos() {
    }

    static JsonNode objeto(JsonMapper json, byte[] corpo) {
        try {
            return objeto(json.readTree(corpo));
        } catch (JacksonException e) {
            // sem a causa: a mensagem do leitor cita o corpo
            throw new InvalidPayloadException();
        }
    }

    static JsonNode objeto(JsonNode no) {
        if (no == null || !no.isObject()) {
            throw new InvalidPayloadException();
        }
        return no;
    }

    static JsonNode lista(JsonNode objeto, String campo) {
        JsonNode no = objeto.get(campo);
        if (no == null || !no.isArray()) {
            throw new InvalidPayloadException();
        }
        return no;
    }

    /** O texto do campo, ou nulo se ele falta ou é nulo. */
    static String opcional(JsonNode objeto, String campo) {
        JsonNode no = objeto.get(campo);
        if (no == null || no.isNull()) {
            return null;
        }
        if (!no.isString()) {
            throw new InvalidPayloadException();
        }
        return no.stringValue();
    }

    static String texto(JsonNode objeto, String campo) {
        String texto = opcional(objeto, campo);
        if (texto == null) {
            throw new InvalidPayloadException();
        }
        return texto;
    }

    /** Texto de 1 a {@code maximo} caracteres. */
    static String texto(JsonNode objeto, String campo, int maximo) {
        return limitado(texto(objeto, campo), maximo);
    }

    static String limitado(String texto, int maximo) {
        if (texto.isEmpty() || texto.codePointCount(0, texto.length()) > maximo) {
            throw new InvalidPayloadException();
        }
        return texto;
    }

    /** Um id do provedor. Vira trecho de caminho, então a forma é conferida. */
    static String id(String texto) {
        if (texto == null || !ID.matcher(texto).matches()) {
            throw new InvalidPayloadException();
        }
        return texto;
    }

    static String id(JsonNode objeto, String campo) {
        return id(texto(objeto, campo));
    }

    static Instant instante(JsonNode objeto, String campo) {
        return instante(texto(objeto, campo));
    }

    static Instant instante(String texto) {
        if (!INSTANTE.matcher(texto).matches()) {
            throw new InvalidPayloadException();
        }
        try {
            return OffsetDateTime.parse(texto).toInstant();
        } catch (DateTimeException e) {
            throw new InvalidPayloadException();
        }
    }
}
