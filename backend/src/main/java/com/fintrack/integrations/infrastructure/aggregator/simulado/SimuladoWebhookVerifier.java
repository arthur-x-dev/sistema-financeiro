package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code X-Signature: t=<epoch>,v1=<hex>}, HMAC-SHA256 sobre {@code t + "." + corpo cru} (docs/integrations.md,
 * seção 6). O corpo só é lido depois de a origem estar provada.
 */
final class SimuladoWebhookVerifier implements WebhookVerifier {

    private static final String ALGORITMO = "HmacSHA256";
    private static final Pattern ASSINATURA = Pattern.compile("t=([0-9]{1,12}),v1=([0-9a-f]{64})");
    private static final long JANELA_EM_SEGUNDOS = 300;

    private final List<SecretKey> chaves = new ArrayList<>();
    private final JsonMapper json;

    SimuladoWebhookVerifier(String atual, String anterior, JsonMapper json) {
        chaves.add(chave(atual));
        if (!anterior.isBlank()) {
            chaves.add(chave(anterior));
        }
        this.json = json;
    }

    private static SecretKey chave(String segredo) {
        return new SecretKeySpec(segredo.getBytes(StandardCharsets.UTF_8), ALGORITMO);
    }

    @Override
    public ProviderId provider() {
        return Simulado.ID;
    }

    @Override
    public VerifiedWebhook verify(WebhookHeaders headers, byte[] rawBody, Instant now) {
        Instant assinado = conferir(headers.all("X-Signature"), rawBody, now);
        JsonNode aviso = Campos.objeto(json, rawBody);
        VerifiedWebhook.Type tipo = switch (Campos.texto(aviso, "type")) {
            case "transactions.available" -> VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE;
            case "connection.changed" -> VerifiedWebhook.Type.CONNECTION_CHANGED;
            default -> throw new InvalidPayloadException();
        };
        return new VerifiedWebhook(Campos.id(aviso, "eventId"), tipo, Campos.id(aviso, "connectionId"),
                Campos.instante(aviso, "occurredAt"), assinado);
    }

    /** Devolve o instante assinado. A janela só é olhada depois de a assinatura valer. */
    private Instant conferir(List<String> cabecalho, byte[] corpo, Instant agora) {
        if (cabecalho.size() != 1) {
            throw new InvalidSignatureException(InvalidSignatureException.Reason.HEADER);
        }
        Matcher partes = ASSINATURA.matcher(cabecalho.get(0));
        if (!partes.matches()) {
            throw new InvalidSignatureException(InvalidSignatureException.Reason.HEADER);
        }
        // o t entra na conta como veio no cabeçalho, sem ser reescrito
        String instante = partes.group(1);
        byte[] recebida = HexFormat.of().parseHex(partes.group(2));
        boolean confere = false;
        for (SecretKey chave : chaves) {
            confere |= MessageDigest.isEqual(hmac(chave, instante, corpo), recebida);
        }
        if (!confere) {
            throw new InvalidSignatureException(InvalidSignatureException.Reason.SIGNATURE);
        }
        long assinado = Long.parseLong(instante);
        if (Math.abs(agora.getEpochSecond() - assinado) > JANELA_EM_SEGUNDOS) {
            throw new InvalidSignatureException(InvalidSignatureException.Reason.WINDOW);
        }
        return Instant.ofEpochSecond(assinado);
    }

    private static byte[] hmac(SecretKey chave, String instante, byte[] corpo) {
        try {
            Mac mac = Mac.getInstance(ALGORITMO);
            mac.init(chave);
            mac.update((instante + ".").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(corpo);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC indisponivel", e);
        }
    }
}
