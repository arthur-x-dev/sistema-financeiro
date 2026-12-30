package com.fintrack.integrations.infrastructure.aggregator.simulado;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.integrations.contrato.WebhookVerifierContrato;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** docs/integrations.md, seção 6: {@code X-Signature: t=<epoch>,v1=<hex>} sobre {@code t + "." + corpo}. */
class SimuladoWebhookVerifierContratoTest extends WebhookVerifierContrato {

    private static final String CABECALHO = "X-Signature";

    @Override
    protected String provedor() {
        return "simulado";
    }

    @Override
    protected byte[] corpo(String idDoEvento, VerifiedWebhook.Type tipo, String referencia, Instant quando) {
        String nome = tipo == VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE ? "transactions.available"
                : "connection.changed";
        return ("{\"eventId\":\"" + idDoEvento + "\",\"type\":\"" + nome + "\",\"connectionId\":\"" + referencia
                + "\",\"occurredAt\":\"" + quando + "\",\"campoNovo\":1}").getBytes(StandardCharsets.UTF_8);
    }

    private static String hex(String chave, String t, byte[] corpo) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chave.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((t + ".").getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(mac.doFinal(corpo));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static WebhookHeaders cabecalho(String valor) {
        return new WebhookHeaders(Map.of(CABECALHO, List.of(valor)));
    }

    @Override
    protected WebhookHeaders assinar(String chave, Instant quando, byte[] corpo) {
        String t = Long.toString(quando.getEpochSecond());
        return cabecalho("t=" + t + ",v1=" + hex(chave, t, corpo));
    }

    @Override
    protected List<WebhookHeaders> malformados(String chave, Instant quando, byte[] corpo) {
        String t = Long.toString(quando.getEpochSecond());
        String v1 = hex(chave, t, corpo);
        return List.of(cabecalho(""), cabecalho("t=" + t), cabecalho("v1=" + v1),
                cabecalho("v1=" + v1 + ",t=" + t), cabecalho("t=" + t + ", v1=" + v1),
                cabecalho("t=" + t + ",v1=" + v1.toUpperCase(Locale.ROOT)), cabecalho("t=" + t + ",v1=" + v1 + "00"),
                cabecalho("t=" + t + ",v1=" + v1.substring(2)), cabecalho("t=" + t + ",v1=" + v1 + ",v1=" + v1),
                cabecalho("x,t=" + t + ",v1=" + v1), cabecalho("t=-1,v1=" + v1),
                cabecalho("t=9999999999999,v1=" + v1), cabecalho("t=999999999999,v1=" + v1),
                new WebhookHeaders(Map.of("X-Assinatura", List.of("t=" + t + ",v1=" + v1))));
    }

    @Test
    void deve_assinar_o_t_como_veio_no_cabecalho_e_nao_ter_caixa_no_nome() {
        // prova: os bytes de t como estão · mata: converter para número e reescrever; nome de cabeçalho com caixa
        byte[] corpo = corpo("test-evento-1", VerifiedWebhook.Type.CONNECTION_CHANGED, "test-conexao-1", OCORRIDO);
        String t = "0" + AGORA.getEpochSecond();
        WebhookHeaders cabecalhos =
                new WebhookHeaders(Map.of("x-SIGNATURE", List.of("t=" + t + ",v1=" + hex(segredo, t, corpo))));

        assertThat(verificador.verify(cabecalhos, corpo, AGORA).eventId()).isEqualTo("test-evento-1");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"eventId\":\"test-evento-1\",|''",
        "\"eventId\":\"test-evento-1\"|\"eventId\":\"a b\"",
        "\"connectionId\":\"test-conexao-1\"|\"connectionId\":\"../x\"",
        "\"type\":\"connection.changed\"|\"type\":\"connection.deleted\"",
        "\"type\":\"connection.changed\"|\"type\":\"CONNECTION_CHANGED\"",
        "\"occurredAt\":\"2026-01-15T11:59:00Z\"|\"occurredAt\":\"ontem\"",
        "\"occurredAt\":\"2026-01-15T11:59:00Z\",|''"})
    void deve_recusar_o_corpo_assinado_e_fora_do_contrato(String de, String para) {
        // prova: seção 6.1 · mata: campo nulo no VerifiedWebhook; tipo desconhecido vira um conhecido
        String bom = new String(corpo("test-evento-1", VerifiedWebhook.Type.CONNECTION_CHANGED, "test-conexao-1",
                OCORRIDO), StandardCharsets.UTF_8);
        byte[] ruim = bom.replace(de, para).getBytes(StandardCharsets.UTF_8);
        assertThat(ruim).isNotEqualTo(bom.getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> verificador.verify(assinar(segredo, AGORA, ruim), ruim, AGORA))
                .isInstanceOf(InvalidPayloadException.class).hasNoCause();
    }
}
