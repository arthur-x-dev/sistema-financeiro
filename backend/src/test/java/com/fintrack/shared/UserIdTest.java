package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code UserId} é o identificador do dono do recurso no kernel (ADR-0001, tabela de módulos, linha {@code shared}):
 * um UUID embrulhado, para que nenhum caso de uso confunda o id do usuário com o id de outro recurso. Valor,
 * não identidade; JSON como string pura.
 */
class UserIdTest {

    private static final UUID UM = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    @Test
    void deve_ser_igual_quando_o_uuid_e_o_mesmo() {
        assertThat(UserId.de(UM)).isEqualTo(UserId.de(UM)).hasSameHashCodeAs(UserId.de(UM));
        assertThat(UserId.de(UM).valor()).isEqualTo(UM);
    }

    @Test
    void deve_ser_diferente_quando_o_uuid_e_outro() {
        assertThat(UserId.de(UM)).isNotEqualTo(UserId.de(UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c")));
    }

    @Test
    void deve_aceitar_o_texto_do_uuid_em_qualquer_caixa_quando_cria_a_partir_de_string() {
        assertThat(UserId.de("0198A1B2-C3D4-7E5F-8A9B-0C1D2E3F4A5B")).isEqualTo(UserId.de(UM));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "nao-e-uuid", "0198a1b2c3d47e5f8a9b0c1d2e3f4a5b", "1; DROP TABLE users"})
    void deve_recusar_com_illegal_argument_quando_o_texto_nao_e_um_uuid(String texto) {
        assertThatThrownBy(() -> UserId.de(texto)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_recusar_nulo_quando_cria_a_partir_de_uuid_ou_de_string() {
        assertThatThrownBy(() -> UserId.de((UUID) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UserId.de((String) null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void deve_mostrar_so_o_uuid_quando_vira_texto() {
        assertThat(UserId.de(UM)).hasToString(UM.toString());
    }

    @Test
    void deve_serializar_como_string_pura_e_ler_de_volta_quando_passa_pelo_json() {
        // dado
        JsonMapper json = JsonMapper.builder().build();

        // quando
        String escrito = json.writeValueAsString(UserId.de(UM));

        // então: «"uuid"», e não {"valor":"uuid"}
        assertThat(escrito).isEqualTo("\"" + UM + "\"");
        assertThat(json.readValue(escrito, UserId.class)).isEqualTo(UserId.de(UM));
    }
}
