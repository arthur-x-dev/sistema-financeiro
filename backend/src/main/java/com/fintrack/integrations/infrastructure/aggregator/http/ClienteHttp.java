package com.fintrack.integrations.infrastructure.aggregator.http;

import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * O cliente HTTP comum aos conectores, um por provedor: 2 s para conectar, 10 s para a resposta inteira, 5 MiB contados
 * no que se lê, sem seguir redirecionamento, com circuit breaker e limite de 10 pedidos por segundo. Só lança os erros
 * da porta, sem causa, e não escreve endereço, cabeçalho nem corpo em lugar nenhum.
 */
public final class ClienteHttp implements AutoCloseable {

    private static final Duration PRAZO_PARA_CONECTAR = Duration.ofSeconds(2);
    private static final Duration PRAZO_DA_RESPOSTA = Duration.ofSeconds(10);
    private static final Duration PRAZO_PELA_VEZ = Duration.ofSeconds(10);
    private static final int PEDIDOS_POR_SEGUNDO = 10;
    private static final int TETO_DE_BYTES = 5 * 1024 * 1024;
    private static final Pattern SEGUNDOS = Pattern.compile("[0-9]+");
    private static final BigInteger ESPERA_MAXIMA = BigInteger.valueOf(3600);

    private final String raiz;
    private final HttpClient http;
    private final TimeLimiter prazo = TimeLimiter.of(PRAZO_DA_RESPOSTA);
    private final RateLimiter limite;
    private final Circuito circuito;

    /** {@code base} já conferido por {@link Enderecos#base(String)}. */
    public ClienteHttp(String provedor, URI base, Clock relogio) {
        String texto = base.toString();
        this.raiz = texto.endsWith("/") ? texto.substring(0, texto.length() - 1) : texto;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(PRAZO_PARA_CONECTAR)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.limite = RateLimiter.of(provedor, RateLimiterConfig.custom()
                .limitForPeriod(PEDIDOS_POR_SEGUNDO)
                .limitRefreshPeriod(Duration.ofSeconds(1))
                .timeoutDuration(PRAZO_PELA_VEZ)
                .build());
        this.circuito = new Circuito(provedor, relogio);
    }

    /** Uma operação da porta: conta uma vez no circuito, com quantos pedidos fizer. */
    public <T> T executar(Function<Canal, T> operacao) {
        return circuito.executar(() -> operacao.apply(this::enviar));
    }

    private Resposta enviar(String metodo, String caminho, Map<String, String> cabecalhos, byte[] corpo) {
        HttpRequest pedido = montar(metodo, caminho, cabecalhos, corpo);
        if (!limite.acquirePermission()) {
            throw new RecusaLocalException();
        }
        AtomicBoolean estourou = new AtomicBoolean();
        CompletableFuture<HttpResponse<byte[]>> troca =
                http.sendAsync(pedido, info -> new CorpoComTeto(TETO_DE_BYTES, estourou));
        try {
            // o HttpRequest.timeout do JDK só vai até os cabeçalhos: o prazo do total é por fora
            return ler(prazo.executeFutureSupplier(() -> troca));
        } catch (InterruptedException e) {
            // quem desistiu fomos nós: o provedor não falhou
            Thread.currentThread().interrupt();
            throw new RecusaLocalException();
        } catch (Exception e) {
            // sem a causa: a do cliente HTTP traz trecho da resposta
            if (estourou.get()) {
                throw new InvalidPayloadException();
            }
            throw new ProviderUnavailableException();
        } finally {
            // abandonada, a troca é cancelada e a conexão, fechada; terminada, isto não faz nada
            troca.cancel(true);
        }
    }

    private HttpRequest montar(String metodo, String caminho, Map<String, String> cabecalhos, byte[] corpo) {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create(raiz + caminho))
                .header("Accept", "application/json")
                .method(metodo, corpo == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        cabecalhos.forEach(pedido::header);
        return pedido.build();
    }

    private static Resposta ler(HttpResponse<byte[]> resposta) {
        // não pedimos compressão: o que vier comprimido não se abre, e o corpo não vale
        boolean comprimida = resposta.headers().firstValue("Content-Encoding")
                .filter(c -> !"identity".equalsIgnoreCase(c))
                .isPresent();
        Duration espera = resposta.headers().firstValue("Retry-After")
                .filter(v -> SEGUNDOS.matcher(v).matches())
                .map(v -> Duration.ofSeconds(new BigInteger(v).min(ESPERA_MAXIMA).longValue()))
                .orElse(null);
        return new Resposta(resposta.statusCode(), espera, comprimida ? new byte[0] : resposta.body());
    }

    @Override
    public void close() {
        http.shutdownNow();
    }
}
