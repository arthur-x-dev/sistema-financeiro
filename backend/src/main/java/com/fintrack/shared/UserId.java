package com.fintrack.shared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Identificador do dono do recurso: um UUID embrulhado, para que nenhum caso de uso confunda o id do usuário com
 * o de outro recurso. Igualdade por valor; no JSON é a string pura do UUID.
 */
public record UserId(UUID valor) {

    private static final Pattern CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    public UserId {
        Objects.requireNonNull(valor, "valor");
    }

    public static UserId de(UUID valor) {
        return new UserId(valor);
    }

    /** Aceita só o texto canônico do UUID, em qualquer caixa; qualquer outro vira {@link IllegalArgumentException}. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static UserId de(String texto) {
        Objects.requireNonNull(texto, "texto");
        if (!CANONICO.matcher(texto).matches()) {
            throw new IllegalArgumentException("identificador de usuario invalido");
        }
        return new UserId(UUID.fromString(texto));
    }

    @JsonValue
    @Override
    public String toString() {
        return valor.toString();
    }
}
