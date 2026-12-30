package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** M-0061, regra 5 da fase: o que entra no outbox leva ids, nunca valor, descrição, credencial nem dado de pessoa. */
class MensagemSemDadoPessoalTest {

    private static final UUID ID = UUID.fromString("01900000-0000-7000-8000-000000000001");

    @Test
    void deve_aceitar_so_ids_nos_dados_do_evento() {
        // prova: o tipo não deixa passar texto nem dinheiro · mata: `Map<String, Object>`; campo de descrição
        assertThat(Arrays.stream(OutboxEvent.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("aggregateType", "aggregateId", "eventType", "data");
        assertThat(Arrays.stream(OutboxEvent.class.getRecordComponents())
                .map(c -> c.getGenericType().getTypeName()))
                .containsExactly("java.lang.String", "java.util.UUID", "java.lang.String",
                        "java.util.Map<java.lang.String, java.util.UUID>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"joao@exemplo.com", "Compra no mercado", "", "integrations.", "integrations.Sync X"})
    void deve_recusar_texto_livre_no_tipo_do_evento(String tipo) {
        // prova: o tipo do evento não é campo de texto · mata: sem conferência do `eventType`
        assertThatThrownBy(() -> new OutboxEvent("Teste", ID, tipo, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"joao@exemplo.com", "Conta do João", ""})
    void deve_recusar_texto_livre_no_tipo_do_agregado_e_nas_chaves(String texto) {
        // prova: nem o agregado nem a chave levam dado de pessoa · mata: conferir só o `eventType`
        assertThatThrownBy(() -> new OutboxEvent(texto, ID, "TransactionCreated", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxEvent("Transaction", ID, "TransactionCreated", Map.of(texto, ID)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_copiar_os_dados_na_criacao() {
        // prova: o evento não muda depois de criado · mata: guardar o mapa de quem chamou
        Map<String, UUID> dados = new HashMap<>(Map.of("connectionId", ID));
        OutboxEvent evento = new OutboxEvent("BankConnection", ID, "integrations.sync-requested", dados);

        dados.put("outro", ID);

        assertThat(evento.data()).containsOnlyKeys("connectionId");
    }
}
