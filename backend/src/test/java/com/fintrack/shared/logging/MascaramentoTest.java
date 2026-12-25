package com.fintrack.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * As regras de mascaramento (ADR-0001 seção 2, "Logs"; ficha M-0001) no nível mais baixo que as prova (P6):
 * {@code Mascaramento.mascarar(String)} é função pura. Valor sensível NUNCA sai; o resto do texto fica como está
 * (máscara que apaga tudo não ajuda a diagnosticar). A chave sensível vale com caixa qualquer (o runner usa locale
 * turco: {@code toLowerCase()} sem {@code Locale.ROOT} transforma "AUTHORIZATION" em "authorızatıon").
 */
@Tag("lgpd")
class MascaramentoTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "e-mail                    | falha ao enviar para test.fulana@exemplo.test agora                  | test.fulana@exemplo.test | falha ao enviar para",
        "e-mail em maiúsculas      | FALHA PARA TEST.FULANA@EXEMPLO.TEST AGORA                            | TEST.FULANA@EXEMPLO.TEST | FALHA PARA",
        "CPF                       | documento 390.533.447-05 inválido                                    | 390.533.447-05 | inválido",
        "cartão com espaços        | cartão 4111 1111 1111 1111 recusado                                  | 4111 1111 1111 1111 | recusado",
        "cartão com hífen          | cartão 5555-5555-5555-4444 recusado                                  | 5555-5555-5555-4444 | recusado",
        "cartão sem separador      | cartão 4111111111111111 recusado                                     | 4111111111111111 | recusado",
        "conta                     | conta=12345-6 bloqueada                                              | 12345-6 | bloqueada",
        "numeroConta               | numeroConta=987654-3 sem saldo                                       | 987654-3 | sem saldo",
        "NUMEROCONTA em maiúsculas | NUMEROCONTA=987654-3 sem saldo                                       | 987654-3 | sem saldo",
        "accessToken               | accessToken=test-abc123def456ghi789 expirou                          | test-abc123def456ghi789 | expirou",
        "refreshToken com dois-pontos | refreshToken: test-refresh-0123456789abcdef revogado              | test-refresh-0123456789abcdef | revogado",
        "Authorization Bearer      | Authorization: Bearer eyJ0ZXN0IjoiZmFrZSJ9.dGVzdA.c2lnbmF0dXJl      | eyJ0ZXN0IjoiZmFrZSJ9.dGVzdA.c2lnbmF0dXJl | Authorization",
        "AUTHORIZATION em maiúsculas | AUTHORIZATION: Bearer test-bearer-abcdefghijklmnop                 | test-bearer-abcdefghijklmnop | AUTHORIZATION",
        "senha                     | senha=test-senha-longa-123 rejeitada                                 | test-senha-longa-123 | rejeitada",
        "password                  | password=test-password-xyz rejeitada                                 | test-password-xyz | rejeitada",
        "chave em JSON             | {\"token\":\"test-json-token-000111\",\"nome\":\"Fulana\"}           | test-json-token-000111 | Fulana"})
    void deve_nao_devolver_o_valor_sensivel_e_manter_o_resto_quando_o_texto_o_contem(
            String rotulo, String texto, String sensivel, String permanece) {
        // quando
        String saida = Mascaramento.mascarar(texto.trim());

        // então
        assertThat(saida).doesNotContain(sensivel.trim());
        assertThat(saida).as("o contexto da mensagem sobrevive").contains(permanece.trim());
    }

    @Test
    void deve_mascarar_todos_os_valores_quando_a_mesma_linha_tem_varios() {
        // dado
        String texto = "usuário test.a@exemplo.test cpf 390.533.447-05 cartão 4111 1111 1111 1111 token=test-tk-0001";

        // quando
        String saida = Mascaramento.mascarar(texto);

        // então
        assertThat(saida).doesNotContain("test.a@exemplo.test", "390.533.447-05", "4111 1111 1111 1111", "test-tk-0001")
                .startsWith("usuário ");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "números e valores         | pedido 12345 no valor de 10.00 BRL para a cliente Fulana",
        "correlationId é UUID      | correlationId=550e8400-e29b-41d4-a716-446655440000 status=ACTIVE",
        "chave parecida não é chave | contabilidade=ok tokenizer=ok departamento=financeiro",
        "data e hora               | 2026-01-15T12:00:00.001Z evento=UserLoggedIn",
        "e-mail sem arroba         | contato fulana ponto exemplo ponto test"})
    void deve_devolver_o_texto_inalterado_quando_nao_ha_dado_sensivel(String rotulo, String texto) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(texto.trim());
    }

    /**
     * M-0030: 16 dos 32 hexadecimais de um UUID podem ser só dígitos (8-4-4 no começo, 4-12 no fim) e a regra de
     * cartão os cortava. Os UUIDs são fixos de propósito: sorteados, o defeito aparece uma vez em centenas.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "16 dígitos no começo     | correlationId=72298592-1365-4387-b7e6-d4730c4cb3de status=ACTIVE",
        "começo, maiúsculas       | correlationId=72298592-1365-4387-B7E6-D4730C4CB3DE status=ACTIVE",
        "16 dígitos no fim        | id 3f2a9c1e-7b4d-4e8a-9123-123456789012 gravado",
        "fim, maiúsculas          | id 3F2A9C1E-7B4D-4E8A-9123-123456789012 gravado",
        "UUID só de dígitos       | id 12345678-1234-1234-1234-123456789012 gravado",
        "dois UUIDs na linha      | 72298592-1365-4387-b7e6-d4730c4cb3de 3f2a9c1e-7b4d-4e8a-9123-123456789012",
        "hífen antes              | marcador-72298592-1365-4387-b7e6-d4730c4cb3de falhou",
        "sublinhado antes         | idem_3f2a9c1e-7b4d-4e8a-9123-123456789012 repetida",
        "sublinhado depois        | arquivo 72298592-1365-4387-b7e6-d4730c4cb3de_extrato.csv",
        "número antes do UUID     | pedido 2026 72298592-1365-4387-b7e6-d4730c4cb3de aceito",
        "número depois do UUID    | 3f2a9c1e-7b4d-4e8a-a123-123456789012 2026 itens"})
    void deve_devolver_o_uuid_inteiro_quando_os_digitos_dele_parecem_um_cartao(String rotulo, String texto) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(texto.trim());
    }

    @Test
    void deve_mascarar_o_cartao_inteiro_quando_ele_vem_depois_de_um_uuid_terminado_em_digitos() {
        // dado: o fim do UUID mais o primeiro bloco do cartão somam 16 dígitos
        String uuid = "3f2a9c1e-7b4d-4e8a-a123-123456789012";

        // quando
        String saida = Mascaramento.mascarar("id " + uuid + " 4111 1111 1111 1111 recusado");

        // então
        assertThat(saida).isEqualTo("id " + uuid + " [MASCARADO] recusado");
    }

    /** Guarda contra vazamento da M-0030: preservar o UUID não pode afrouxar o que já era mascarado. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "cartão depois de UUID | 550e8400-e29b-41d4-a716-446655440000 4111111111111111"
            + " | 550e8400-e29b-41d4-a716-446655440000 [MASCARADO]",
        "cartão antes de UUID | 4111 1111 1111 1111 550e8400-e29b-41d4-a716-446655440000"
            + " | [MASCARADO] 550e8400-e29b-41d4-a716-446655440000",
        "UUID-cartão | 550e8400-e29b-41d4-a716-446655440000-4111-1111-1111-1111"
            + " | 550e8400-e29b-41d4-a716-446655440000-[MASCARADO]",
        "cartão-UUID | 4111-1111-1111-1111-550e8400-e29b-41d4-a716-446655440000"
            + " | [MASCARADO]-550e8400-e29b-41d4-a716-446655440000",
        "hífen antes do cartão | cartao-4111-1111-1111-1111 ok | cartao-[MASCARADO] ok",
        "hífen depois do cartão | 4111 1111 1111 1111- fim | [MASCARADO]- fim",
        "começo de UUID sem o resto | ref 72298592-1365-4387-xyz | ref [MASCARADO]-xyz",
        "último grupo longo demais | ref 72298592-1365-4387-b7e6-d4730c4cb3de0 | ref [MASCARADO]-b7e6-d4730c4cb3de0",
        "UUID em chave sensível | token=test-72298592-1365-4387-b7e6-d4730c4cb3de fim | token=[MASCARADO] fim"})
    void deve_continuar_mascarando_quando_o_dado_sensivel_esta_perto_de_um_uuid(
            String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    @Test
    void deve_devolver_nulo_e_vazio_como_vieram_quando_nao_ha_o_que_mascarar() {
        assertThat(Mascaramento.mascarar(null)).isNull();
        assertThat(Mascaramento.mascarar("")).isEmpty();
    }
}
