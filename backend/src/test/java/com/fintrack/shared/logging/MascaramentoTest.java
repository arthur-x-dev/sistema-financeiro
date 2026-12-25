package com.fintrack.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.Random;
import java.util.regex.Pattern;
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
        "UUID em chave sensível | token=test-72298592-1365-4387-b7e6-d4730c4cb3de fim | token=[MASCARADO] fim",
        "primeiro grupo longo demais | ref x12345678-abcd-abcd-1234-123456789012"
            + " | ref x12345678-abcd-abcd-[MASCARADO]"})
    void deve_continuar_mascarando_quando_o_dado_sensivel_esta_perto_de_um_uuid(
            String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    /**
     * M-0030 (emenda): a regra de cartão vale para 16 ou mais dígitos em blocos de 4. Com exatamente 16, um número
     * vizinho deslocava a janela e deixava parte do cartão à mostra. O número vizinho some junto: custo aceito.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "UUID, número, cartão   | id 3f2a9c1e-7b4d-4e8a-a123-123456789012 1234 4111 1111 1111 1111 recusado"
            + " | id 3f2a9c1e-7b4d-4e8a-a123-123456789012 [MASCARADO] recusado",
        "UUID, ano, cartão      | 550e8400-e29b-41d4-a716-446655440000 2026 4111 1111 1111 1111"
            + " | 550e8400-e29b-41d4-a716-446655440000 [MASCARADO]",
        "um número antes        | vence 2026 4111 1111 1111 1111 ok | vence [MASCARADO] ok",
        "dois números antes     | lote 0001 2026 4111 1111 1111 1111 ok | lote [MASCARADO] ok",
        "número antes, hífens   | ref 2026-4111-1111-1111-1111 ok | ref [MASCARADO] ok",
        "número depois          | 4111 1111 1111 1111 2026 ok | [MASCARADO] ok",
        "20 dígitos colados     | doc 41111111111111112026 ok | doc [MASCARADO] ok"})
    void deve_mascarar_o_cartao_inteiro_quando_ha_blocos_de_4_digitos_junto_dele(
            String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    /** Guarda contra excesso da emenda: só 16 dígitos ou mais, e só em blocos inteiros de 4. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "12 dígitos em três blocos | lote 2026 4111 1111 fim         | lote 2026 4111 1111 fim",
        "17 dígitos colados        | cod 41111111111111112 fim       | cod 41111111111111112 fim",
        "número de 3 antes         | cvv 123 4111 1111 1111 1111 fim | cvv 123 [MASCARADO] fim",
        "número de 3 depois        | 4111 1111 1111 1111 123 fim     | [MASCARADO] 123 fim"})
    void deve_deixar_como_esta_o_que_nao_completa_um_bloco_de_4_ou_nao_chega_a_16_digitos(
            String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    /** M-0030: somam 16 dígitos ou mais, mas só um espaço ou um hífen faz de dois grupos um número só. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "texto entre os grupos | pedido 2026 itens 4111 1111 1111 fim",
        "dois espaços          | cod 4111 1111  1111 1111 fim",
        "barra                 | cod 4111/1111/1111/1111 fim"})
    void deve_deixar_como_esta_os_grupos_que_nao_sao_vizinhos(String rotulo, String texto) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(texto.trim());
    }

    /**
     * M-0030 (emenda): o texto de log não tem tamanho máximo. Um grupo repetido com separador opcional usa a pilha a
     * cada volta no {@code java.util.regex} e estoura com alguns milhares de blocos. Com hífen ou colado a sequência é
     * curta porque, até a M-0031, a regra de e-mail levava tempo quadrático num texto sem espaço.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "com espaços | '4111 ' | 50000",
        "com hífens  | '4111-' | 3000",
        "colados     | '4111'  | 3000"})
    void deve_mascarar_sem_estourar_quando_o_texto_tem_uma_sequencia_longa_de_blocos(
            String rotulo, String bloco, int vezes) {
        // dado
        String texto = "cod " + bloco.repeat(vezes) + "4111 fim";

        // quando
        String saida = Mascaramento.mascarar(texto);

        // então
        assertThat(saida).isEqualTo("cod [MASCARADO] fim");
    }

    @Test
    void deve_devolver_o_texto_inalterado_sem_estourar_quando_a_sequencia_longa_nao_fecha_em_blocos_de_4() {
        // dado: os blocos colados mais um dígito
        String texto = "cod " + "4111".repeat(3000) + "1 fim";

        // quando
        String saida = Mascaramento.mascarar(texto);

        // então
        assertThat(saida).isEqualTo(texto);
    }

    /**
     * M-0031 (decisão do gate, item do ponto): o ponto passa a separar blocos de um cartão como o espaço e o hífen.
     * Se a decisão for recusada, este método sai inteiro e a linha {@code ponto} volta à guarda dos não vizinhos.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "só pontos              | cartão 4111.1111.1111.1111 recusado        | cartão [MASCARADO] recusado",
        "ponto, espaço e hífen  | cartão 4111.1111 1111-1111 recusado        | cartão [MASCARADO] recusado",
        "número antes, pontos   | ref 2026.4111.1111.1111.1111 ok            | ref [MASCARADO] ok",
        "ponto final depois     | cartão 4111.1111.1111.1111.                | cartão [MASCARADO].",
        "12 dígitos             | versão 2026.1111.2222 fim                  | versão 2026.1111.2222 fim",
        "endereço IP            | origem 192.168.100.200 porta 8080          | origem 192.168.100.200 porta 8080",
        "dois pontos seguidos   | cod 4111.1111..1111.1111 fim               | cod 4111.1111..1111.1111 fim"})
    void deve_tratar_o_ponto_como_separador_de_blocos_de_cartao(String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    /**
     * M-0031: a regra de e-mail levava tempo quadrático num trecho longo sem espaço (30 s com 48 000 caracteres). Os
     * tamanhos são folgados dos dois lados: a regra antiga leva dezenas de segundos, a linear leva milissegundos.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "sem arroba                    | a | 60000 | ''               | 0     | ''",
        "parte local e domínio longos  | a | 30000 | @                | 15000 | 1.",
        "e-mail depois do trecho longo | a | 60000 | ' test@x.test'   | 0     | ''"})
    void deve_mascarar_em_tempo_linear_quando_o_texto_tem_um_trecho_longo_sem_espaco(
            String rotulo, String bloco, int vezes, String meio, int vezesDoFim, String fim) {
        // dado
        String inicio = bloco.repeat(vezes);
        String texto = inicio + meio + fim.repeat(vezesDoFim);
        String esperado = texto.replace("test@x.test", "[MASCARADO]");

        // quando
        String saida = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> Mascaramento.mascarar(texto));

        // então
        assertThat(saida).isEqualTo(esperado);
    }

    /** M-0031: o e-mail seguinte pode começar colado onde o anterior terminou, no meio de um trecho sem espaço. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "colado por um dígito      | de test.a@exemplo.test1test.b@exemplo.test fim | de [MASCARADO][MASCARADO] fim",
        "colado por um sublinhado  | de test.a@exemplo.test_test.b@exemplo.test fim | de [MASCARADO][MASCARADO] fim",
        "colado por um ponto       | de test.a@exemplo.test.c1@exemplo.test fim     | de [MASCARADO][MASCARADO] fim",
        "arroba sem domínio antes  | de test@@test.b@exemplo.test fim               | de test@@[MASCARADO] fim"})
    void deve_mascarar_os_dois_emails_quando_eles_vem_colados(String rotulo, String texto, String esperado) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(esperado.trim());
    }

    @Test
    void deve_mascarar_o_email_inteiro_quando_a_parte_local_ou_o_dominio_sao_longos() {
        assertThat(Mascaramento.mascarar("de " + "x".repeat(300) + "@exemplo.test fim")).isEqualTo("de [MASCARADO] fim");
        assertThat(Mascaramento.mascarar("de test@" + "a.".repeat(300) + "test fim")).isEqualTo("de [MASCARADO] fim");
    }

    /**
     * M-0031: corrigir o tempo não muda o que é e-mail. A referência é a expressão anterior à correção, comparada em
     * textos curtos (sem 16 dígitos, CPF nem chave sensível, para só a regra de e-mail agir), com semente fixa.
     */
    @Test
    void deve_mascarar_os_mesmos_emails_que_a_regra_anterior_em_textos_sorteados() {
        Pattern anterior = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
        String[] pecas = {"a", "Z", "1", ".", "@", "-", "_", "%", "+", " ", "#", "co", "@x.io", "é"};
        Random sorteio = new Random(31);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder texto = new StringBuilder();
            for (int n = 2 + sorteio.nextInt(8); n > 0; n--) {
                texto.append(pecas[sorteio.nextInt(pecas.length)]);
            }
            String entrada = texto.toString();

            assertThat(Mascaramento.mascarar(entrada)).as("entrada «%s»", entrada)
                    .isEqualTo(anterior.matcher(entrada).replaceAll("[MASCARADO]"));
        }
    }

    @Test
    void deve_devolver_nulo_e_vazio_como_vieram_quando_nao_ha_o_que_mascarar() {
        assertThat(Mascaramento.mascarar(null)).isNull();
        assertThat(Mascaramento.mascarar("")).isEmpty();
    }
}
