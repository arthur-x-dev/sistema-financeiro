import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * HEALTHCHECK da imagem distroless (sem shell nem curl): consulta o /actuator/health da porta de gestão e sai com 0
 * só se a resposta for 200 com status UP. Compilado no estágio de build; nada do produto o importa.
 */
public final class Healthcheck {

    private Healthcheck() {
    }

    public static void main(String[] args) throws Exception {
        String porta = System.getenv().getOrDefault("MANAGEMENT_SERVER_PORT", "8081");
        HttpClient cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        HttpRequest pedido = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + porta + "/actuator/health"))
                .timeout(Duration.ofSeconds(3)).GET().build();
        try {
            HttpResponse<String> resposta = cliente.send(pedido, HttpResponse.BodyHandlers.ofString());
            boolean saudavel = resposta.statusCode() == 200 && resposta.body().contains("\"status\":\"UP\"");
            System.exit(saudavel ? 0 : 1);
        } catch (java.io.IOException | InterruptedException e) {
            System.exit(1);
        }
    }
}
