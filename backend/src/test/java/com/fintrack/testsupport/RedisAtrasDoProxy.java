package com.fintrack.testsupport;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * Um Redis só deste uso atrás de um Toxiproxy (ADR-0002 B10), para derrubar, pendurar e devolver o Redis sem mexer no
 * singleton de {@link Containers}. Singleton por JVM.
 */
public final class RedisAtrasDoProxy {

    private static final int PORTA = 8666;
    private static final Network REDE = Network.newNetwork();
    private static final GenericContainer<?> REDIS = new GenericContainer<>(Imagens.redis())
            .withNetwork(REDE).withNetworkAliases("redis-do-proxy").withExposedPorts(6379);
    private static final ToxiproxyContainer TOXIPROXY = new ToxiproxyContainer(Imagens.toxiproxy()).withNetwork(REDE);
    private static final Proxy PROXY;

    static {
        REDIS.start();
        TOXIPROXY.start();
        try {
            PROXY = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort())
                    .createProxy("redis", "0.0.0.0:" + PORTA, "redis-do-proxy:6379");
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui criar o proxy do Redis", e);
        }
    }

    private RedisAtrasDoProxy() {
    }

    public static String host() {
        return TOXIPROXY.getHost();
    }

    public static int porta() {
        return TOXIPROXY.getMappedPort(PORTA);
    }

    /** O que há no Redis de verdade, visto por dentro (funciona com o proxy derrubado). */
    public static long chaves() {
        try {
            return Long.parseLong(REDIS.execInContainer("redis-cli", "dbsize").getStdout().strip());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Apaga tudo, como um Redis reiniciado sem persistência (funciona com o proxy derrubado). */
    public static void esvaziar() {
        try {
            REDIS.execInContainer("redis-cli", "flushall");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Conexão recusada ou derrubada. */
    public static void derrubar() {
        agir(PROXY::disable);
    }

    /**
     * A conexão abre e a resposta não chega (60 s de atraso). Usa {@code latency} porque o cliente Java do Toxiproxy monta
     * o tipo com {@code toLowerCase()} sem Locale: no locale turco da suíte, {@code timeout} vira {@code tımeout}.
     */
    public static void pendurar() {
        agir(() -> PROXY.toxics().latency("buraco", ToxicDirection.DOWNSTREAM, 60_000));
    }

    public static void devolver() {
        agir(() -> {
            for (var toxico : PROXY.toxics().getAll()) {
                toxico.remove();
            }
            PROXY.enable();
        });
    }

    private interface Acao {
        void rodar() throws IOException;
    }

    private static void agir(Acao acao) {
        try {
            acao.rodar();
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui mexer no proxy do Redis", e);
        }
    }
}
