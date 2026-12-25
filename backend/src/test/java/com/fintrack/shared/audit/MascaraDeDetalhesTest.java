package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;

import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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

    /**
     * M-0031: número não passava pela regra. O {@code jsonb} grava {@code 4.111111111111111E15} por extenso, então
     * vale o valor inteiro do número, não o texto do {@code toString}.
     */
    static Stream<Arguments> numerosQueSaoCartao() {
        return Stream.of(
                arguments("Long", 4111111111111111L),
                arguments("Long negativo", -4111111111111111L),
                arguments("AtomicLong", new AtomicLong(4111111111111111L)),
                arguments("BigInteger", new BigInteger("4111111111111111")),
                arguments("BigInteger de 20 dígitos", new BigInteger("41111111111111112026")),
                arguments("BigDecimal", new BigDecimal("4111111111111111")),
                arguments("BigDecimal com centavos zerados", new BigDecimal("4111111111111111.00")),
                arguments("BigDecimal em notação científica", new BigDecimal("4.111111111111111E+15")),
                arguments("Double", 4111111111111111d));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("numerosQueSaoCartao")
    void deve_mascarar_o_numero_quando_o_valor_inteiro_dele_tem_a_forma_de_um_cartao(String rotulo, Number numero) {
        // quando
        Map<String, Object> saida = MascaraDeDetalhes.mascarar(
                Map.of("cartao", numero, "lista", List.of(numero), "aninhado", Map.of("n", numero)));

        // então
        assertThat(saida).containsOnly(
                Map.entry("cartao", "[MASCARADO]"),
                Map.entry("lista", List.of("[MASCARADO]")),
                Map.entry("aninhado", Map.of("n", "[MASCARADO]")));
    }

    static Stream<Arguments> numerosQueNaoSaoCartao() {
        return Stream.of(
                arguments("centavos comuns", 123456L),
                arguments("Integer", Integer.MAX_VALUE),
                arguments("15 dígitos", 411111111111111L),
                arguments("17 dígitos", 41111111111111112L),
                arguments("id de 19 dígitos", Long.MAX_VALUE),
                arguments("BigInteger de 18 dígitos", new BigInteger("411111111111111111")),
                arguments("valor com escala", new BigDecimal("1234.50")),
                arguments("fração de 16 dígitos", new BigDecimal("0.3333333333333333")),
                arguments("Double com 16 casas", 1.0 / 3),
                arguments("parte inteira de 16 dígitos com centavos", new BigDecimal("4111111111111111.50")),
                arguments("NaN", Double.NaN),
                arguments("infinito", Double.POSITIVE_INFINITY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("numerosQueNaoSaoCartao")
    void deve_manter_o_numero_com_o_mesmo_tipo_e_valor_quando_ele_nao_tem_a_forma_de_um_cartao(
            String rotulo, Number numero) {
        assertThat(MascaraDeDetalhes.mascarar(Map.of("valor", numero)).get("valor")).isSameAs(numero);
    }
}
