package com.fintrack.integrations.domain.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * M-0059: a fronteira de troca do conector (Fase 3, seção 3.1; ADR-0001, seção 5, nota D2). A forma é o que fica caro
 * de mudar, por isso é conferida por inteiro.
 */
class PortasDoConectorTest {

    private static final Instant AGORA = Instant.parse("2026-12-30T12:00:00Z");

    private static List<String> operacoes(Class<?> porta) {
        return Arrays.stream(porta.getDeclaredMethods()).filter(m -> !m.isSynthetic()).map(PortasDoConectorTest::forma)
                .toList();
    }

    private static String forma(Method m) {
        assertThat(m.getExceptionTypes()).as("%s não declara exceção checada", m.getName()).isEmpty();
        return (m.getGenericReturnType().getTypeName() + " " + m.getName() + "("
                + Arrays.stream(m.getGenericParameterTypes()).map(t -> t.getTypeName()).collect(Collectors.joining(","))
                + ")").replaceAll("(?:[a-z]+\\.)+", "");
    }

    private static List<String> componentes(Class<?> tipo) {
        return Arrays.stream(tipo.getRecordComponents())
                .map(c -> c.getGenericType().getTypeName().replaceAll("(?:[a-z]+\\.)+", "") + " " + c.getName())
                .toList();
    }

    @Test
    void deve_ter_no_conector_exatamente_as_seis_operacoes() {
        // prova: a forma da D2 · mata: `startConnection` com UserId; `fetchStatus` devolvendo só o estado; operação a
        // mais ou a menos; consulta recebendo referência sem a credencial aberta
        assertThat(BankConnector.class).isInterface();
        assertThat(operacoes(BankConnector.class)).containsExactlyInAnyOrder(
                "ProviderId provider()",
                "ConnectionStart startConnection(ConnectionRequest)",
                "ConnectionState fetchStatus(ConnectionAccess)",
                "List<ExternalAccount> fetchAccounts(ConnectionAccess)",
                "TransactionPage fetchTransactions(ConnectionAccess,Instant,Cursor)",
                "void revoke(ConnectionAccess)");
    }

    @Test
    void deve_receber_no_verificador_os_bytes_crus_e_o_instante() {
        // prova: a assinatura é sobre os bytes recebidos · mata: corpo como String; verificador lendo o relógio
        assertThat(WebhookVerifier.class).isInterface();
        assertThat(operacoes(WebhookVerifier.class)).containsExactlyInAnyOrder(
                "ProviderId provider()", "VerifiedWebhook verify(WebhookHeaders,byte[],Instant)");
    }

    @Test
    void deve_levar_no_pedido_de_conexao_e_no_webhook_so_o_que_a_fase_permite() {
        // prova: nada da pessoa vai ao provedor e nada do corpo do webhook entra · mata: userId ou e-mail no pedido;
        // campo com o corpo ou com valor no VerifiedWebhook
        assertThat(componentes(ConnectionRequest.class))
                .containsExactly("UUID connectionId", "UUID institutionId", "URI returnUrl");
        assertThat(componentes(VerifiedWebhook.class)).containsExactly(
                "String eventId", "VerifiedWebhook$Type type", "String providerRef", "Instant occurredAt",
                "Instant signedAt"); // M-0068: o instante da assinatura, que a coluna signed_at guarda
        assertThat(VerifiedWebhook.Type.values())
                .containsExactlyInAnyOrder(VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE,
                        VerifiedWebhook.Type.CONNECTION_CHANGED);
        assertThat(componentes(ConnectionState.class))
                .containsExactly("ConnectionStatus status", "Instant consentExpiresAt");
        assertThat(componentes(ConnectionStart.class))
                .containsExactly("String providerRef", "ConnectionCredential credential", "Handoff handoff");
        assertThat(componentes(ConnectionAccess.class))
                .containsExactly("String providerRef", "ConnectionCredential credential");
        // referência e credencial podem faltar
        assertThat(new ConnectionStart(null, null, new Handoff(Handoff.Type.WIDGET, null, "test-widget", AGORA))
                .providerRef()).isNull();
        assertThat(new ConnectionRequest(UUID.randomUUID(), null, URI.create("https://exemplo.com/volta"))
                .institutionId()).isNull();
        assertThat(new ConnectionState(ConnectionStatus.PENDING, null).consentExpiresAt()).isNull();
    }

    @Test
    void deve_exigir_no_handoff_o_campo_do_tipo_dele() {
        // prova: o front recebe o que o tipo pede · mata: REDIRECT sem url ou WIDGET sem token aceitos; sem prazo
        URI url = URI.create("https://exemplo.com/consentimento");

        assertThat(new Handoff(Handoff.Type.REDIRECT, url, null, AGORA).url()).isEqualTo(url);
        assertThat(new Handoff(Handoff.Type.WIDGET, null, "test-widget", AGORA).token()).isEqualTo("test-widget");
        assertThatThrownBy(() -> new Handoff(Handoff.Type.REDIRECT, null, "test-widget", AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Handoff(Handoff.Type.WIDGET, url, null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Handoff(Handoff.Type.REDIRECT, url, null, null))
                .isInstanceOfAny(IllegalArgumentException.class, NullPointerException.class);
    }

    private static ExternalTransaction transacao(String valor) {
        return new ExternalTransaction("test-tx-1", "test-conta-1", Money.of(valor, "BRL"),
                ExternalTransaction.Direction.DEBIT, ExternalTransaction.Status.PENDING, AGORA, "Padaria", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-0.01"})
    void deve_recusar_transacao_sem_valor_positivo(String valor) {
        // prova: o sinal vira direção no adaptador · mata: sem a conferência; `< 0` no lugar de `<= 0`
        assertThatThrownBy(() -> transacao(valor)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_aceitar_a_menor_transacao_positiva_com_direcao_e_estado() {
        // prova: o modelo único · mata: direção ou estado a mais ou a menos
        assertThat(transacao("0.01").amount()).isEqualTo(Money.of("0.01", "BRL"));
        assertThat(componentes(ExternalTransaction.class)).containsExactly("String externalId",
                "String externalAccountId", "Money amount", "ExternalTransaction$Direction direction",
                "ExternalTransaction$Status status", "Instant bookedAt", "String description", "String merchantName");
        assertThat(ExternalTransaction.Direction.values()).extracting(Enum::name)
                .containsExactlyInAnyOrder("DEBIT", "CREDIT");
        assertThat(ExternalTransaction.Status.values()).extracting(Enum::name)
                .containsExactlyInAnyOrder("PENDING", "POSTED");
    }

    private static ExternalAccount conta(String quatro, Money saldo) {
        return new ExternalAccount("test-conta-1", ExternalAccount.Type.CREDIT_CARD, "Cartão", quatro,
                new CurrencyCode("BRL"), saldo);
    }

    @Test
    void deve_aceitar_conta_sem_saldo_sem_final_e_com_divida() {
        // prova: saldo e final são opcionais, e a dívida do cartão é negativa · mata: exigir saldo positivo ou presente
        assertThat(conta(null, null).balance()).isNull();
        assertThat(conta("0042", Money.of("-350.00", "BRL")).balance()).isEqualTo(Money.of("-350.00", "BRL"));
        assertThat(ExternalAccount.Type.values()).extracting(Enum::name)
                .containsExactlyInAnyOrder("CHECKING", "SAVINGS", "CREDIT_CARD", "INVESTMENT", "OTHER");
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "12345", "4111111111111111", "12a4", ""})
    void deve_recusar_final_de_conta_que_nao_seja_quatro_digitos(String quatro) {
        // prova: número inteiro de conta ou cartão não entra no modelo · mata: sem a conferência; `\d{4,}`
        assertThatThrownBy(() -> conta(quatro, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_recusar_saldo_em_moeda_diferente_da_conta() {
        // prova: uma conta, uma moeda · mata: sem a conferência
        assertThatThrownBy(() -> conta(null, Money.of("1.00", "USD"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_dizer_na_pagina_quantos_itens_pulou_e_se_ha_outra() {
        // prova: docs/integrations.md, «Item inválido» · mata: página sem a contagem; contagem negativa aceita; lista
        // que o adaptador ainda muda depois; página vazia tratada como a última
        List<ExternalTransaction> itens = new ArrayList<>(List.of(transacao("1.00")));
        TransactionPage pagina = new TransactionPage(itens, new Cursor("test-cursor"), 2);
        itens.clear();

        assertThat(pagina.items()).hasSize(1);
        assertThatThrownBy(() -> pagina.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(pagina.skipped()).isEqualTo(2);
        assertThat(new TransactionPage(List.of(), new Cursor("test-cursor"), 0).next()).isNotNull();
        assertThat(new TransactionPage(List.of(), null, 0).next()).isNull();
        assertThatThrownBy(() -> new TransactionPage(List.of(), null, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_tratar_o_cursor_como_texto_opaco() {
        // prova: a paginação é do adaptador · mata: número de página ou deslocamento no tipo; método que o interpreta;
        // valor alterado (trim, decodificação)
        String qualquer = " p=2&x=%2F;{}\u00e9 ";

        assertThat(new Cursor(qualquer).value()).isEqualTo(qualquer);
        assertThat(componentes(Cursor.class)).containsExactly("String value");
        assertThat(Arrays.stream(Cursor.class.getDeclaredMethods()).filter(m -> !m.isSynthetic()).map(Method::getName))
                .isSubsetOf("value", "equals", "hashCode", "toString");
    }

    @Test
    void deve_achar_o_cabecalho_sem_depender_de_caixa_nem_de_locale() {
        // prova: cabeçalho HTTP não tem caixa, e a suíte roda em turco · mata: busca exata no mapa; `toLowerCase()`
        // sem Locale.ROOT (o I vira i sem ponto); devolver só o primeiro (a assinatura repetida sumiria)
        WebhookHeaders cabecalhos = new WebhookHeaders(Map.of("X-SIGNATURE", List.of("test-a", "test-b")));

        assertThat(cabecalhos.all("x-signature")).containsExactly("test-a", "test-b");
        assertThat(cabecalhos.all("X-Signature")).containsExactly("test-a", "test-b");
        assertThat(cabecalhos.all("x-outro")).isEmpty();
        // o mesmo nome em duas grafias é repetição · mata: a última grafia sobrescrevendo a anterior
        assertThat(new WebhookHeaders(Map.of("X-Signature", List.of("test-a"), "x-signature", List.of("test-b")))
                .all("x-signature")).containsExactlyInAnyOrder("test-a", "test-b");
    }

    @Test
    void deve_ter_so_os_quatro_erros_na_porta_do_conector() {
        // prova: nenhuma outra exceção atravessa a porta · mata: um quinto tipo; base aberta a subclasse de fora
        assertThat(BankConnectorException.class).isAbstract().isSealed();
        assertThat(RuntimeException.class).isAssignableFrom(BankConnectorException.class);
        assertThat(BankConnectorException.class.getPermittedSubclasses()).containsExactlyInAnyOrder(
                ConsentExpiredException.class, ConsentRevokedException.class, ProviderUnavailableException.class,
                InvalidPayloadException.class);
        assertThat(BankConnectorException.class.getPermittedSubclasses())
                .allSatisfy(tipo -> assertThat(java.lang.reflect.Modifier.isFinal(tipo.getModifiers())).isTrue());
        // assinatura é do verificador, e não do conector
        assertThat(RuntimeException.class).isAssignableFrom(InvalidSignatureException.class);
        assertThat(BankConnectorException.class.isAssignableFrom(InvalidSignatureException.class)).isFalse();
    }

    @Test
    void deve_levar_a_espera_pedida_pelo_provedor_quando_houver() {
        // prova: o retry respeita o Retry-After · mata: espera perdida; espera inventada quando não veio
        assertThat(new ProviderUnavailableException(Duration.ofSeconds(7)).retryAfter())
                .contains(Duration.ofSeconds(7));
        assertThat(new ProviderUnavailableException().retryAfter()).isEmpty();
    }

    @Test
    void nao_deve_aceitar_causa_nos_erros_da_porta() {
        // prova: a causa de um parser ou de um cliente HTTP traz trecho do corpo, que não vai a log · mata: construtor
        // que recebe Throwable
        for (Class<?> tipo : BankConnectorException.class.getPermittedSubclasses()) {
            assertThat(tipo.getDeclaredConstructors()).as(tipo.getSimpleName()).allSatisfy(c -> assertThat(
                    Arrays.stream(c.getParameterTypes()).noneMatch(Throwable.class::isAssignableFrom)).isTrue());
        }
    }

    @Test
    void deve_ter_o_dado_cifrado_com_o_kid_fora_dos_bytes() {
        // prova: a M-0064 grava `credentials_enc` e `credentials_key_id` · mata: kid embutido e sem componente próprio
        assertThat(Arrays.stream(EncryptedCredential.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("kid", "data");
        assertThat(operacoes(CredentialCipher.class)).containsExactlyInAnyOrder(
                "EncryptedCredential encrypt(UUID,ConnectionCredential)",
                "ConnectionCredential decrypt(UUID,EncryptedCredential)");
    }
}
