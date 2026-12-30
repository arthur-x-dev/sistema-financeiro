package com.fintrack.shared.web;

import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;

/**
 * A regra de todo texto do corpo JSON: sem U+0000, que o Postgres não guarda, e sem surrogate sem par, que não tem
 * forma em UTF-8. Registrada no Jackson da aplicação; quem tem desserializador próprio de texto chama {@link #exigir}.
 */
@JacksonComponent
public class TextoDeEntrada extends StringDeserializer {

    @Override
    public String deserialize(JsonParser p, DeserializationContext contexto) {
        return exigir(super.deserialize(p, contexto), contexto);
    }

    public static String exigir(String texto, DeserializationContext contexto) {
        // codePoints() junta o par num ponto só: o que sobra na faixa dos surrogates está solto
        if (texto != null && texto.codePoints()
                .anyMatch(c -> c == 0 || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            // o valor fica fora da mensagem: pode ser uma senha
            return contexto.reportInputMismatch(String.class, "texto com U+0000 ou surrogate solto");
        }
        return texto;
    }
}
