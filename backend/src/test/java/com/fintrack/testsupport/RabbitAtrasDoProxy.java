package com.fintrack.testsupport;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import org.testcontainers.containers.Network;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * Um RabbitMQ só deste uso atrás de um Toxiproxy (ADR-0002 B10), para derrubar e devolver o broker sem mexer no
 * singleton de {@link Containers}. Singleton por JVM.
 */
public final class RabbitAtrasDoProxy {

    private static final int PORTA = 8666;
    private static final Network REDE = Network.newNetwork();
    private static final RabbitMQContainer RABBITMQ = new RabbitMQContainer(Imagens.rabbitmq())
            .withNetwork(REDE).withNetworkAliases("rabbit-do-proxy");
    private static final ToxiproxyContainer TOXIPROXY = new ToxiproxyContainer(Imagens.toxiproxy()).withNetwork(REDE);
    private static final Proxy PROXY;

    static {
        RABBITMQ.start();
        TOXIPROXY.start();
        try {
            PROXY = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort())
                    .createProxy("rabbit", "0.0.0.0:" + PORTA, "rabbit-do-proxy:5672");
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui criar o proxy do RabbitMQ", e);
        }
    }

    private RabbitAtrasDoProxy() {
    }

    public static String host() {
        return TOXIPROXY.getHost();
    }

    public static int porta() {
        return TOXIPROXY.getMappedPort(PORTA);
    }

    /** O broker visto por fora do proxy. */
    public static RabbitMQContainer broker() {
        return RABBITMQ;
    }

    /** Conexões derrubadas e recusadas. */
    public static void derrubar() {
        try {
            PROXY.disable();
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui mexer no proxy do RabbitMQ", e);
        }
    }

    /**
     * O que se manda chega ao broker, e a resposta dele não volta (60 s de atraso): confirmação que não vem. Usa
     * {@code latency} pelo motivo do {@link RedisAtrasDoProxy#pendurar()}.
     */
    public static void pendurar() {
        try {
            PROXY.toxics().latency("buraco", ToxicDirection.DOWNSTREAM, 60_000);
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui mexer no proxy do RabbitMQ", e);
        }
    }

    public static void devolver() {
        try {
            for (var toxico : PROXY.toxics().getAll()) {
                toxico.remove();
            }
            PROXY.enable();
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui mexer no proxy do RabbitMQ", e);
        }
    }
}
