package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * O {@code details} da trilha (M-0030), no nível mais baixo que o prova: identificador não é dado pessoal e tem de
 * chegar inteiro à auditoria. A gravação no banco é provada em {@code TrilhaDeAuditoriaIT}.
 */
@Tag("lgpd")
class MascaraDeDetalhesTest {

    private static final String COMECO = "72298592-1365-4387-b7e6-d4730c4cb3de";

    private static final String FIM = "3f2a9c1e-7b4d-4e8a-9123-123456789012";

    @Test
    void deve_preservar_os_uuids_e_mascarar_o_cartao_e_o_token_quando_o_details_os_traz() {
        // dado
        Map<String, Object> detalhes = Map.of(
                "objeto", UUID.fromString(COMECO),
                "lista", List.of(FIM),
                "aninhado", Map.of("origem", "lote-" + COMECO),
                "cartao", "4111 1111 1111 1111",
                "token", COMECO);

        // quando
        Map<String, Object> saida = MascaraDeDetalhes.mascarar(detalhes);

        // então
        assertThat(saida).containsOnly(
                Map.entry("objeto", COMECO),
                Map.entry("lista", List.of(FIM)),
                Map.entry("aninhado", Map.of("origem", "lote-" + COMECO)),
                Map.entry("cartao", "[MASCARADO]"),
                Map.entry("token", "[MASCARADO]"));
    }
}
