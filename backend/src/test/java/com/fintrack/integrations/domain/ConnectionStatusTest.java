package com.fintrack.integrations.domain;

import static com.fintrack.integrations.domain.ConnectionStatus.ACTIVE;
import static com.fintrack.integrations.domain.ConnectionStatus.ERROR;
import static com.fintrack.integrations.domain.ConnectionStatus.EXPIRED;
import static com.fintrack.integrations.domain.ConnectionStatus.PENDING;
import static com.fintrack.integrations.domain.ConnectionStatus.REVOKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** M-0059: a máquina de estados do ADR-0001, seção 5, com as quatro transições da nota de 2026-12-30. */
class ConnectionStatusTest {

    /** O diagrama inteiro, destino por origem. Par que não está aqui, e não é o próprio estado, é recusado. */
    private static final Map<ConnectionStatus, Set<ConnectionStatus>> DIAGRAMA = Map.of(
            PENDING, Set.of(ACTIVE, ERROR, REVOKED),
            ACTIVE, Set.of(EXPIRED, REVOKED, ERROR),
            EXPIRED, Set.of(ACTIVE, REVOKED),
            ERROR, Set.of(ACTIVE, EXPIRED, REVOKED),
            REVOKED, Set.of());

    @Test
    void deve_ter_so_os_cinco_estados() {
        // prova: o diagrama não ganha estado · mata: um sexto estado (ex.: DISABLED para o provedor trocado)
        assertThat(ConnectionStatus.values()).containsExactlyInAnyOrder(PENDING, ACTIVE, EXPIRED, REVOKED, ERROR);
    }

    @ParameterizedTest
    @EnumSource(ConnectionStatus.class)
    void deve_aceitar_recusar_ou_ignorar_cada_destino_conforme_o_diagrama(ConnectionStatus origem) {
        // prova: os 25 pares · mata: uma das 11 transições a menos; uma a mais (PENDING→EXPIRED, EXPIRED→ERROR,
        // REVOKED→ACTIVE); recusa devolvida como `false` em vez de exceção
        for (ConnectionStatus destino : ConnectionStatus.values()) {
            String par = origem + " -> " + destino;
            if (destino == origem) {
                // prova: repetir o estado não é transição · mata: `true` (evento e trilha repetidos); exceção
                assertThat(origem.changesTo(destino)).as(par).isFalse();
            } else if (DIAGRAMA.get(origem).contains(destino)) {
                assertThat(origem.changesTo(destino)).as(par).isTrue();
            } else {
                assertThatThrownBy(() -> origem.changesTo(destino)).as(par)
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining(origem.name())
                        .hasMessageContaining(destino.name());
            }
        }
    }
}
