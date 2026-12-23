package com.fintrack.auth.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0007: o hash que vai ao banco não muda por fora do registro, nem na entrada nem pelo acessor. */
@Tag("seguranca")
class NovoRefreshTokenTest {

    private static final Instant CRIADO = Instant.parse("2026-01-15T12:00:00Z");

    private static NovoRefreshToken com(byte[] hash) {
        return new NovoRefreshToken(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), hash, CRIADO,
                CRIADO.plusSeconds(60));
    }

    @Test
    void deve_guardar_o_hash_que_recebeu_quando_o_array_de_quem_chamou_muda_depois() {
        // prova: cópia na entrada · mata: construtor sem hash.clone()
        byte[] hash = {1, 2, 3};
        NovoRefreshToken token = com(hash);

        hash[0] = 9;

        assertThat(token.hash()).containsExactly(1, 2, 3);
    }

    @Test
    void deve_guardar_o_hash_quando_o_array_devolvido_pelo_acessor_muda() {
        // prova: cópia na saída · mata: acessor que devolve o array de dentro
        NovoRefreshToken token = com(new byte[] {1, 2, 3});

        token.hash()[0] = 9;

        assertThat(token.hash()).containsExactly(1, 2, 3);
    }
}
