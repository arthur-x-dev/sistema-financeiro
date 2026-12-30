package com.fintrack.shared.web;

import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.math.BigDecimal;
import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;

/**
 * A forma JSON do dinheiro, {@code {"amount":"10.00","currency":"BRL"}}, registrada no Jackson da aplicação. A entrada
 * é estrita: o que foge da forma é recusado no campo do dinheiro, sem arredondar nem converter.
 */
@JacksonComponent
public class DinheiroJson {

    private static final int MAXIMO_DE_DIGITOS_INTEIROS = 12;

    public static class Escrita extends ValueSerializer<Money> {

        @Override
        public void serialize(Money dinheiro, JsonGenerator gerador, SerializationContext contexto) {
            gerador.writeStartObject(dinheiro);
            gerador.writeStringProperty("amount", dinheiro.amount().toPlainString());
            gerador.writeStringProperty("currency", dinheiro.currency().code());
            gerador.writeEndObject();
        }
    }

    public static class Leitura extends ValueDeserializer<Money> {

        @Override
        public Money deserialize(JsonParser p, DeserializationContext contexto) {
            JsonNode no = contexto.readTree(p);
            // com dois campos e os dois sendo texto, não sobra lugar para um terceiro
            if (no.size() != 2 || !no.path("amount").isString() || !no.path("currency").isString()) {
                return recusar(contexto);
            }
            CurrencyCode moeda;
            try {
                moeda = new CurrencyCode(no.path("currency").asString());
            } catch (IllegalArgumentException e) {
                return recusar(contexto);
            }
            String valor = no.path("amount").asString();
            if (!temAForma(valor, moeda.decimalPlaces())) {
                return recusar(contexto);
            }
            return new Money(new BigDecimal(valor), moeda);
        }

        private static Money recusar(DeserializationContext contexto) {
            return contexto.reportInputMismatch(Money.class, "dinheiro fora da forma esperada");
        }
    }

    // sem expressão regular com grupo opcional para as casas: o find-sec-bugs a acusa de ReDOS
    private static boolean temAForma(String valor, int casas) {
        String semSinal = valor.startsWith("-") ? valor.substring(1) : valor;
        int ponto = semSinal.indexOf('.');
        if (ponto < 0) {
            return saoDigitos(semSinal, MAXIMO_DE_DIGITOS_INTEIROS);
        }
        return saoDigitos(semSinal.substring(0, ponto), MAXIMO_DE_DIGITOS_INTEIROS)
                && saoDigitos(semSinal.substring(ponto + 1), casas);
    }

    // só ASCII: Character.isDigit e o BigDecimal aceitam dígito árabe e de largura cheia
    private static boolean saoDigitos(String texto, int maximo) {
        return !texto.isEmpty() && texto.length() <= maximo && texto.chars().allMatch(c -> c >= '0' && c <= '9');
    }
}
