package com.fintrack.integrations;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * M-0068: o provedor visto de fora, com um cliente HTTP cru. Cada instância sai de um endereço de origem próprio em
 * {@code 127.0.0.0/8}: a cota de recusas é por IP, e nenhum caso gasta a de outro.
 */
public final class Webhooks implements AutoCloseable {

    public static final String SIMULADO = "/api/v1/webhooks/simulado";

    private final int porta;
    private final String segredo;
    private final HttpClient http;

    public Webhooks(int porta, String segredo) {
        this.porta = porta;
        this.segredo = segredo;
        ThreadLocalRandom sorteio = ThreadLocalRandom.current();
        String origem = "127." + sorteio.nextInt(1, 255) + "." + sorteio.nextInt(1, 255) + "." + sorteio.nextInt(2, 255);
        try {
            this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .localAddress(InetAddress.getByName(origem)).build();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String idDeEvento() {
        return "test-evento-" + UUID.randomUUID();
    }

    public static byte[] corpo(String evento, String tipo, String referencia, Instant quando) {
        return ("{\"eventId\":\"" + evento + "\",\"type\":\"" + tipo + "\",\"connectionId\":\"" + referencia
                + "\",\"occurredAt\":\"" + quando + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    /** O cabeçalho {@code X-Signature} da seção 6.2 de docs/integrations.md. */
    public static String assinatura(String chave, Instant quando, byte[] corpo) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chave.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((quando.getEpochSecond() + ".").getBytes(StandardCharsets.US_ASCII));
            return "t=" + quando.getEpochSecond() + ",v1=" + HexFormat.of().formatHex(mac.doFinal(corpo));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public HttpResponse<String> assinado(byte[] corpo, Instant agora) {
        return enviar(SIMULADO, corpo, assinatura(segredo, agora, corpo));
    }

    public HttpResponse<String> enviar(String caminho, byte[] corpo, String... assinaturas) {
        HttpRequest.Builder pedido = pedido(caminho).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo));
        for (String assinatura : assinaturas) {
            pedido.header("X-Signature", assinatura);
        }
        return mandar(pedido);
    }

    /** Sem {@code Content-Length}: o corpo vai em pedaços. */
    public HttpResponse<String> semTamanho(byte[] corpo, String assinatura) {
        return mandar(pedido(SIMULADO).header("Content-Type", "application/json").header("X-Signature", assinatura)
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(corpo))));
    }

    public HttpResponse<String> comTipo(String tipo, byte[] corpo, String assinatura) {
        return mandar(pedido(SIMULADO).header("Content-Type", tipo).header("X-Signature", assinatura)
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo)));
    }

    private HttpRequest.Builder pedido(String caminho) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + porta + caminho))
                .timeout(java.time.Duration.ofSeconds(30));
    }

    private HttpResponse<String> mandar(HttpRequest.Builder pedido) {
        try {
            return http.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        http.close();
    }
}
