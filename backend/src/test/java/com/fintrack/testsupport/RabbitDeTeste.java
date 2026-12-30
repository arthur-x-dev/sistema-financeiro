package com.fintrack.testsupport;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.awaitility.Awaitility;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.yaml.snakeyaml.Yaml;

/**
 * Um vhost só deste uso no broker (M-0061): o RabbitMQ é um só para a suíte, e outro contexto em cache não pode
 * declarar, consumir nem encher as filas que o caso observa. A topologia se lê pela API de gestão e as mensagens,
 * pelo cliente AMQP.
 */
public final class RabbitDeTeste {

    private final RabbitMQContainer broker;
    private final String vhost;

    private RabbitDeTeste(RabbitMQContainer broker, String vhost) {
        this.broker = broker;
        this.vhost = vhost;
    }

    public static RabbitDeTeste vhostNovo() {
        RabbitMQContainer broker = Containers.rabbitmq();
        RabbitDeTeste novo = new RabbitDeTeste(broker, "teste-" + UUID.randomUUID());
        novo.gestao("PUT", "/api/vhosts/" + novo.vhost, "");
        novo.gestao("PUT", "/api/permissions/" + novo.vhost + "/" + broker.getAdminUsername(),
                "{\"configure\":\".*\",\"write\":\".*\",\"read\":\".*\"}");
        return novo;
    }

    /** O vhost padrão de um broker que o próprio teste subiu. */
    public static RabbitDeTeste padraoDe(RabbitMQContainer broker) {
        return new RabbitDeTeste(broker, "/");
    }

    /** Aponta a aplicação para este vhost; o resto da conexão vem de quem registrou o broker. */
    public void registrar(DynamicPropertyRegistry registro) {
        registro.add("spring.rabbitmq.virtual-host", () -> vhost);
    }

    public Map<String, Object> exchange(String nome) {
        return objeto("/api/exchanges/" + codificado() + "/" + nome);
    }

    public Map<String, Object> fila(String nome) {
        return objeto("/api/queues/" + codificado() + "/" + nome);
    }

    /** Os nomes das filas do vhost. */
    @SuppressWarnings("unchecked")
    public List<String> filas() {
        List<Map<String, Object>> todas = new Yaml().load(gestao("GET", "/api/queues/" + codificado(), null));
        return todas.stream().map(f -> (String) f.get("name")).toList();
    }

    /** {@code origem -> chave} das ligações de uma fila, sem a ligação implícita ao exchange padrão. */
    @SuppressWarnings("unchecked")
    public List<String> ligacoes(String fila) {
        List<Map<String, Object>> todas = new Yaml()
                .load(gestao("GET", "/api/queues/" + codificado() + "/" + fila + "/bindings", null));
        return todas.stream().filter(l -> !"".equals(l.get("source")))
                .map(l -> l.get("source") + " -> " + l.get("routing_key")).toList();
    }

    public interface NoCanal<T> {
        T fazer(Channel canal) throws IOException;
    }

    public <T> T comCanal(NoCanal<T> acao) {
        ConnectionFactory fabrica = new ConnectionFactory();
        fabrica.setHost(broker.getHost());
        fabrica.setPort(broker.getAmqpPort());
        fabrica.setUsername(broker.getAdminUsername());
        fabrica.setPassword(broker.getAdminPassword());
        fabrica.setVirtualHost(vhost);
        try (Connection conexao = fabrica.newConnection(); Channel canal = conexao.createChannel()) {
            return acao.fazer(canal);
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("falha ao falar com o broker de teste", e);
        }
    }

    /** Publica como um terceiro, direto no broker. */
    public void publicar(String exchange, String chave, String messageId, Map<String, Object> cabecalhos, String corpo) {
        comCanal(canal -> {
            canal.basicPublish(exchange, chave, new AMQP.BasicProperties.Builder().messageId(messageId)
                    .contentType("application/json").deliveryMode(2).headers(cabecalhos).build(),
                    corpo.getBytes(StandardCharsets.UTF_8));
            return null;
        });
    }

    /** Tira tudo da fila, na ordem. Fila que ainda não existe é fila vazia. */
    public List<GetResponse> esvaziar(String fila) {
        if (!filas().contains(fila)) {
            return List.of();
        }
        return comCanal(canal -> {
            List<GetResponse> mensagens = new ArrayList<>();
            for (GetResponse m = canal.basicGet(fila, true); m != null; m = canal.basicGet(fila, true)) {
                mensagens.add(m);
            }
            return mensagens;
        });
    }

    /** Espera a fila ter {@code quantas} mensagens e as tira. */
    public List<GetResponse> esperar(String fila, int quantas, Duration ate) {
        List<GetResponse> recebidas = new ArrayList<>();
        Awaitility.await().atMost(ate).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            recebidas.addAll(esvaziar(fila));
            org.assertj.core.api.Assertions.assertThat(recebidas).as("mensagens em %s", fila)
                    .hasSizeGreaterThanOrEqualTo(quantas);
        });
        return recebidas;
    }

    private String codificado() {
        return URLEncoder.encode(vhost, StandardCharsets.UTF_8);
    }

    private Map<String, Object> objeto(String caminho) {
        return new Yaml().load(gestao("GET", caminho, null));
    }

    private String gestao(String metodo, String caminho, String corpo) {
        String credencial = Base64.getEncoder().encodeToString(
                (broker.getAdminUsername() + ":" + broker.getAdminPassword()).getBytes(StandardCharsets.UTF_8));
        HttpRequest pedido = HttpRequest.newBuilder(URI.create(broker.getHttpUrl() + caminho))
                .header("Authorization", "Basic " + credencial)
                .header("Content-Type", "application/json")
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo))
                .build();
        try (HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            HttpResponse<String> resposta = cliente.send(pedido, HttpResponse.BodyHandlers.ofString());
            if (resposta.statusCode() >= 300) {
                throw new AssertionError(metodo + " " + caminho + " respondeu " + resposta.statusCode());
            }
            return resposta.body();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
