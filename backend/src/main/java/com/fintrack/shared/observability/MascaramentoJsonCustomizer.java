package com.fintrack.shared.observability;

import com.fintrack.shared.logging.Mascaramento;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * Liga o {@link Mascaramento} ao log estruturado: todo valor de texto do JSON (mensagem, pilha de exceção, MDC)
 * passa por {@code Mascaramento.mascarar} antes de ser escrito. Configurado em
 * {@code logging.structured.json.customizer}.
 */
public class MascaramentoJsonCustomizer implements StructuredLoggingJsonMembersCustomizer<Object> {

    @Override
    public void customize(JsonWriter.Members<Object> members) {
        members.applyingValueProcessor(ValueProcessor.of(String.class, Mascaramento::mascarar));
    }
}
